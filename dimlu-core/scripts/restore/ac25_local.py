"""Local-only Docker and process boundaries for the AC-25 synthetic drill."""
import contextlib
import json
import os
import re
import subprocess
import time
from datetime import datetime, timezone
from pathlib import Path
from urllib.request import ProxyHandler, build_opener

PG = 'postgres:16.16'
RUSTFS = 'rustfs/rustfs:1.0.7'
REDIS = 'redis:7.4.12'
PGDATA = '/var/lib/postgresql/data'
LABEL = 'dev.dimlu.ac25.run'
HTTP = build_opener(ProxyHandler({}))


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def run(args, *, env=None, data=None, timeout=45, combined=False):
    result = subprocess.run(args, input=data, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT if combined else subprocess.PIPE,
                            env=env, timeout=timeout, check=False)
    require(result.returncode == 0, f'{args[0]} {args[1]} failed ({result.returncode}): '
            f'{(result.stderr or result.stdout).decode("utf-8", errors="replace").strip()}')
    return result.stdout


def wait_for(probe, what, seconds=40):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        result = probe()
        if result:
            return result
        time.sleep(0.25)
    raise RuntimeError(f'timed out waiting for {what}')


def utc():
    return datetime.now(timezone.utc)


class LocalDocker:
    def __init__(self, run_id):
        require(re.fullmatch(r'ac25-[a-f0-9]{12}', run_id), 'invalid drill ID')
        self.run_id = run_id
        self.env = {k: v for k, v in os.environ.items() if not k.upper().startswith('DOCKER_')}
        context = run(['docker', 'context', 'show'], env=self.env).decode().strip()
        endpoints = json.loads(run(['docker', 'context', 'inspect', context], env=self.env))
        host = endpoints[0]['Endpoints']['docker']['Host']
        require(re.fullmatch(r'npipe:////\./pipe/(dockerDesktopLinuxEngine|docker_engine)', host)
                or host in ('unix:///var/run/docker.sock',
                            (Path.home() / '.docker/desktop/docker.sock').as_uri().replace('file:', 'unix:', 1)),
                'only a supported local Docker socket is allowed')
        self.docker = ['docker', '--host', host]
        self.net = run_id + '-net'
        self.services = {}
        self.volumes = set()
        self.helper_count = 0
        require(self.cmd('info', '--format', '{{.OSType}}').strip() == b'linux', 'Linux Docker required')
        for image in (PG, RUSTFS, REDIS):
            self.cmd('image', 'inspect', image)

    def cmd(self, *args, env=None, data=None, timeout=45, combined=False):
        return run(self.docker + list(args), env=self.env | (env or {}), data=data, timeout=timeout,
                   combined=combined)

    def inspect(self, kind, name):
        return json.loads(self.cmd(kind, 'inspect', name))[0]

    def network(self):
        require(self.net not in self.cmd('network', 'ls', '--format', '{{.Name}}').decode().splitlines(),
                'drill network already exists')
        self.cmd('network', 'create', '--driver', 'bridge', '--label', f'{LABEL}={self.run_id}', self.net)
        self.check_network()

    def check_network(self):
        info = self.inspect('network', self.net)
        require(info['Driver'] == 'bridge' and (info['Labels'] or {}).get(LABEL) == self.run_id
                and all(v['Name'] in self.services and self.services[v['Name']][0] == cid
                        for cid, v in (info['Containers'] or {}).items()),
                'drill network is not dedicated')

    def new_volume(self, role):
        name = f'{self.run_id}-{role}'
        require(name not in self.cmd('volume', 'ls', '--format', '{{.Name}}').decode().splitlines(),
                f'volume already exists: {name}')
        self.cmd('volume', 'create', '--driver', 'local', '--label', f'{LABEL}={self.run_id}', name)
        self.volumes.add(name)
        self.check_volume(name)
        return name

    def check_volume(self, name):
        info = self.inspect('volume', name)
        users = self.cmd('ps', '-a', '--filter', f'volume={name}', '--format', '{{.Names}}').decode().splitlines()
        require(name in self.volumes and info['Driver'] == 'local' and not info['Options']
                and (info['Labels'] or {}).get(LABEL) == self.run_id
                and all(user in self.services and name in self.services[user][2].values() for user in users),
                f'volume is not dedicated: {name}')

    def mounts(self, mounts, readonly=()):
        args = []
        for dest, name in mounts.items():
            self.check_volume(name)
            args += ['--mount', f'type=volume,src={name},dst={dest},volume-nocopy'
                     + (',readonly' if dest in readonly else '')]
        return args

    def helper(self, mounts, *command, readonly=(), network=False, env=None, data=None, timeout=45):
        self.helper_count += 1
        net = self.net if network else 'none'
        self.check_network()
        # Pass variable names only; Docker takes their values from the child environment.
        return self.cmd('run', '--rm', '--pull=never', '--network', net,
                        '--name', f'{self.run_id}-helper-{self.helper_count}',
                        '--label', f'{LABEL}={self.run_id}', '--tmpfs', PGDATA,
                        *(['-i'] if data is not None else []), *self.mounts(mounts, readonly),
                        *[arg for key in (env or {}) for arg in ('-e', key)], PG, *command,
                        env=env, data=data, timeout=timeout, combined=True)

    def empty(self, name):
        self.helper({'/check': name}, 'sh', '-ec', 'test -z "$(ls -A /check)"', readonly=('/check',))

    def service(self, role, image, port, mounts, *, env=None, readonly=(), command=()):
        self.check_network()
        name = self.run_id + '-' + role
        container_id = self.cmd('create', '--pull=never', '--name', name, '--network', self.net,
                                '--label', f'{LABEL}={self.run_id}', '-p', f'127.0.0.1::{port}',
                                *self.mounts(mounts, readonly),
                                *[arg for key in (env or {}) for arg in ('-e', key)], image, *command,
                                env=env).decode().strip()
        require(re.fullmatch('[0-9a-f]{64}', container_id), 'unexpected Docker container ID')
        self.services[name] = (container_id, image, mounts, frozenset(readonly), port)
        self.check_service(name)
        self.cmd('start', container_id)
        return name, self.binding(name)

    def check_service(self, name, running=False):
        self.check_network()
        container_id, image, mounts, readonly, port = self.services[name]
        obj = self.inspect('container', container_id)
        for vol in mounts.values():
            self.check_volume(vol)
        expected_mounts = {(dest, vol, dest not in readonly) for dest, vol in mounts.items()}
        require(obj['Id'] == container_id and obj['Name'] == '/' + name and obj['Config']['Image'] == image
                and (obj['Config']['Labels'] or {}).get(LABEL) == self.run_id
                and obj['HostConfig']['NetworkMode'] == self.net
                and all(m['Type'] == 'volume' for m in obj['Mounts'])
                and {(m['Destination'], m['Name'], m['RW']) for m in obj['Mounts']} == expected_mounts,
                f'unexpected drill container identity, network or mounts: {name}')
        key = f'{port}/tcp'
        requested = obj['HostConfig']['PortBindings'] or {}
        require(set(requested) == {key} and len(requested[key]) == 1
                and requested[key][0]['HostIp'] == '127.0.0.1', f'non-loopback requested binding: {name}')
        if not running:
            return container_id
        published = {k: v for k, v in (obj['NetworkSettings']['Ports'] or {}).items() if v}
        require(obj['State']['Running'] and set(obj['NetworkSettings']['Networks']) == {self.net}
                and set(published) == {key} and len(published[key]) == 1
                and published[key][0]['HostIp'] == '127.0.0.1', f'unexpected live binding: {name}')
        return container_id, int(published[key][0]['HostPort'])

    def binding(self, name):
        return self.check_service(name, running=True)[1]

    def stop(self, name):
        container_id, _ = self.check_service(name, running=True)
        self.cmd('stop', '--time', '10', container_id)
        require(not self.inspect('container', container_id)['State']['Running'], f'container did not stop: {name}')

    def logs(self, name):
        return self.cmd('logs', self.check_service(name), combined=True)

    def exec(self, name, *args, data=None):
        container_id, _ = self.check_service(name, running=True)
        return self.cmd('exec', '-i', container_id, *args, data=data)

    def psql(self, name, sql=None, *, schema=None):
        args = ('psql', '-X', '-v', 'ON_ERROR_STOP=1', '-U', 'dimlu', '-d', 'dimlu', '-At')
        return self.exec(name, *args, *(['-c', sql] if sql else []), data=schema).decode().strip()

    def endpoints(self, *names):
        result = {}
        for name in names:
            host_port = self.binding(name)
            cid, image, mounts, readonly, port = self.services[name]
            result[name] = {'id': cid, 'image': image, 'containerPort': port,
                            'host': '127.0.0.1', 'hostPort': host_port,
                            'volumes': {dest: {'name': vol, 'readOnly': dest in readonly}
                                        for dest, vol in mounts.items()}}
        return {'network': self.net, 'requiredLabel': f'{LABEL}={self.run_id}', 'services': result}


def clean_env():
    keys = {'path', 'home', 'systemroot', 'windir', 'temp', 'tmp', 'userprofile', 'localappdata', 'appdata'}
    return {k: v for k, v in os.environ.items() if k.lower() in keys}


@contextlib.contextmanager
def app(jar, log, env):
    with log.open('xb') as output:
        process = subprocess.Popen(['java', '-Duser.timezone=UTC', '-jar', str(jar),
                                    '--spring.config.location=classpath:/application.yml',
                                    '--server.address=127.0.0.1', '--server.port=0'],
                                   stdout=output, stderr=subprocess.STDOUT, env=clean_env() | env)
        try:
            def ready():
                require(process.poll() is None, f'JAR exited; see {log.name}')
                match = re.search(r'Tomcat started on port (\d+)', log.read_text(encoding='utf-8', errors='replace'))
                if not match:
                    return None
                base = 'http://127.0.0.1:' + match.group(1)
                try:
                    with HTTP.open(base + '/internal/health', timeout=2) as response:
                        result = json.load(response)
                        if result['data']['rustfsProbe'] is True:
                            return base
                except OSError:
                    return None

            yield wait_for(ready, 'loopback JAR with healthy storage')
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=12)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait(timeout=10)
