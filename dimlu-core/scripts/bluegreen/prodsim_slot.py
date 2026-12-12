"""Local slot: plan/preflight/up/health <blue|green>. Stop up in its owning terminal."""
import argparse
import json
import re
import shutil
import subprocess
import sys
import time
from functools import partial
from html.parser import HTMLParser
from http.server import SimpleHTTPRequestHandler
from pathlib import Path
from threading import Thread
from urllib.parse import unquote, urlsplit
from uuid import NAMESPACE_URL, uuid4, uuid5

from prodsim_common import (HTTP, LABEL, PORTS, REPO, RUNTIME, SLOT_LABEL, SLOTS,
                            Fail, LoopbackServer, clean_env, docker_host, lock, name, ports_free,
                            require, require_managed, run, write_json)

JAR = REPO / 'dimlu-core/target/dimlu-core.jar'
SCHEMA = REPO / 'dimlu-core/db/schema.sql'
DIST = REPO / 'outputs/prod-sim-build/dist'
IMAGES = {'pg': 'postgres:16.16', 'redis': 'redis:7.4.12', 'rustfs': 'rustfs/rustfs:1.0.7'}
BINDINGS = {'pg': {'pg': 5432}, 'redis': {'redis': 6379}, 'rustfs': {'rustfs': 9000, 'console': 9001}}
MOUNTS = {'pg': '/var/lib/postgresql/data', 'redis': '/data', 'rustfs': '/data'}
SPA = re.compile(r'/(?:[\w-]+(?:/(?:workbench|editor|preview|admin)(?:/[\w-]+)*)?|'
                 r'(?:editor|apps|auth|admin)(?:/[\w-]+)+)/?\Z')
RUST_IMAGE = {'User': 'rustfs', 'Entrypoint': ['/etc/rustfs/entrypoint.sh'], 'Cmd': ['rustfs']}


def identity(slot, role):
    return str(uuid5(NAMESPACE_URL, f'https://dimlu.invalid/prod-sim/{slot}/{role}'))


def app_env(slot, values):
    p = PORTS[slot]
    return values | {
        'DIMLU_PG_URL': f'jdbc:postgresql://127.0.0.1:{p["pg"]}/dimlu', 'DIMLU_PG_USER': 'dimlu',
        'DIMLU_REDIS_URL': f'redis://127.0.0.1:{p["redis"]}',
        'DIMLU_RUSTFS_ENDPOINT': f'http://127.0.0.1:{p["rustfs"]}', 'DIMLU_RUSTFS_BUCKET': f'prod-sim-{slot}-bundles',
        'DIMLU_P1_TENANT_ID': identity(slot, 'tenant'), 'DIMLU_P1_USER_ID': identity(slot, 'user'),
        # P0-A：kid 不是密钥，按槽位固定即可；两槽共用保证蓝绿切换后历史 release 仍可验签。
        'DIMLU_P1_SIGNING_ACTIVE_KID': 'prod-sim-v1',
        'SERVER_ADDRESS': '127.0.0.1', 'DIMLU_SERVER_PORT': str(p['backend']),
    }


def container_env(role, values):
    if role == 'pg':
        return {'POSTGRES_USER': 'dimlu', 'POSTGRES_DB': 'dimlu', 'TZ': 'UTC',
                'POSTGRES_PASSWORD': values['DIMLU_PG_PASSWORD']}
    if role == 'rustfs':
        return {'RUSTFS_VOLUMES': '/data/rustfs0', 'RUSTFS_ADDRESS': '0.0.0.0:9000',
                'RUSTFS_CONSOLE_ADDRESS': '0.0.0.0:9001', 'RUSTFS_CONSOLE_ENABLE': 'true',
                'RUSTFS_OBS_LOGGER_LEVEL': 'info', 'RUSTFS_ACCESS_KEY': values['DIMLU_RUSTFS_ACCESS_KEY'],
                'RUSTFS_SECRET_KEY': values['DIMLU_RUSTFS_SECRET_KEY']}
    return {}


class ModuleEntries(HTMLParser):
    def __init__(self):
        super().__init__()
        self.modules = []

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag == 'script' and attrs.get('type') == 'module' and 'src' in attrs:
            self.modules.append(attrs['src'] or '')


# Recognize the current Vite compiled import.meta.env object, not a flag-name occurrence.
# Follow static imports and the deliberate lazy main() load in src/bootstrap.ts.
# Arbitrary lazy routes, modulepreload and stray JS are not startup proof.
STATIC_IMPORT = re.compile(r'''(?:^|[;\n])\s*(?:import\s*(?:[^;"'`\n]*?\bfrom\s*)?|export\s+[^;"'`\n]*?\bfrom\s*)["']\./([\w.-]+\.js)["']''')
STARTUP_MAIN = re.compile(r'''\(\s*\)\s*=>\s*import\(\s*["'`]\./(main-[\w-]+\.js)["'`]\s*\)''')
DRAFT_VALUE = re.compile(r'''(?:\{|,)\s*(?:VITE_DIMLU_SERVER_DRAFT|"VITE_DIMLU_SERVER_DRAFT"|'VITE_DIMLU_SERVER_DRAFT')\s*:\s*(["'`])([^"'`]*)\1\s*(?=[,}])''')


def check_dist():
    root = DIST.resolve()
    require(root == DIST, 'prod-sim dist path must not redirect outside the dedicated build path')

    def local_file(relative):
        path = root / relative
        require(path.is_file() and path.resolve().is_relative_to(root), f'dedicated build file missing or outside dist: {relative}')
        return path

    entries = ModuleEntries()
    entries.feed(local_file('index.html').read_text('utf-8'))
    local_file('canvas-runtime.html')
    require(entries.modules and all(re.fullmatch(r'/assets/[\w.-]+\.js', p) for p in entries.modules),
            'dedicated build index.html has no supported local module entry')
    entry_paths = {p[1:] for p in entries.modules}
    js = list(entry_paths)
    seen, values = set(), set()
    while js:
        relative = js.pop()
        if relative in seen:
            continue
        seen.add(relative)
        source = local_file(relative).read_text('utf-8')
        values.update(value for _, value in DRAFT_VALUE.findall(source))
        js.extend('assets/' + dep for dep in STATIC_IMPORT.findall(source))
        if relative in entry_paths and 'startup-status' in source:
            startup = set(STARTUP_MAIN.findall(source))
            require(len(startup) == 1, 'dedicated bootstrap has no unambiguous lazy business entry')
            js.extend('assets/' + dep for dep in startup)
    require(bool(values) and values <= {'1', 'true'},
            'dedicated startup module graph does not prove VITE_DIMLU_SERVER_DRAFT=1')
    return len(seen)


class SlotDocker:
    def __init__(self, slot, run_id):
        self.slot, self.run_id, self.cli = slot, run_id, docker_host()
        self.labels = {LABEL: run_id, SLOT_LABEL: slot}
        self.args = [arg for k, v in self.labels.items() for arg in ('--label', f'{k}={v}')]

    def resource(self, role):
        return name(self.slot, self.run_id, role)

    def cmd(self, *args, **kwargs):
        return run(self.cli + list(args), **kwargs)

    def field(self, kind, ref, expression):
        return json.loads(self.cmd(kind, 'inspect', '--format', '{{json ' + expression + '}}', ref))

    def owned(self, kind, role, ref=None):
        candidate = self.resource(role)
        ref = ref or candidate
        fields = ' .Config.Labels' if kind == 'container' else ' .Labels'
        labels = self.field(kind, ref, fields.strip()) or {}
        require(all(labels.get(k) == v for k, v in self.labels.items()), f'unowned {kind}: {candidate}')
        if kind == 'container':
            require(self.field(kind, ref, '.Name') == '/' + candidate
                    and self.field(kind, ref, '.Id') == ref, 'container identity mismatch')
        elif kind == 'volume':
            require(self.field(kind, ref, '.Name') == candidate and self.field(kind, ref, '.Driver') == 'local'
                    and not self.field(kind, ref, '.Options'), 'volume identity mismatch')
        else:
            require(self.field(kind, ref, '.Name') == candidate and self.field(kind, ref, '.Driver') == 'bridge',
                    'network identity mismatch')
        return ref

    def check_images(self):
        for image in IMAGES.values():
            self.field('image', image, '.Id')
        image = IMAGES['rustfs']
        for field, expected in RUST_IMAGE.items():
            require(self.field('image', image, '.Config.' + field) == expected, 'unexpected RustFS image startup metadata')
        require('/data' in self.field('image', image, '.Config.Volumes'), 'RustFS image does not declare /data')

    def fresh(self):
        for kind, roles in (('network', ('net',)), ('volume', tuple(r + 'data' for r in IMAGES)),
                            ('container', (*IMAGES, 'init'))):
            args = ('ls', '-a') if kind == 'container' else ('ls',)
            existing = self.cmd(kind, *args, '--format', '{{.Names}}' if kind == 'container' else '{{.Name}}')
            require(not set(existing.decode().splitlines()) & {self.resource(r) for r in roles},
                    f'{kind} name collision; refusing to reuse resources')

    def create_storage(self):
        net = self.cmd('network', 'create', '--driver', 'bridge', *self.args, self.resource('net')).decode().strip()
        self.owned('network', 'net', net)
        for role in IMAGES:
            vol = self.resource(role + 'data')
            self.cmd('volume', 'create', '--driver', 'local', *self.args, vol)
            self.owned('volume', role + 'data')
        # Separate no-network, --rm helper, touching only the just-created empty volume.
        self.cmd('run', '--rm', '--pull=never', '--network', 'none', '--name', self.resource('init'),
                 *self.args, '--tmpfs', MOUNTS['pg'], '--mount', self.mount('rustfs'), '--entrypoint', 'sh', IMAGES['pg'],
                 '-ec', 'test -z "$(ls -A /data)"; mkdir /data/rustfs0; chown 10001:10001 /data /data/rustfs0; '
                 'test "$(stat -c %u:%g /data/rustfs0)" = 10001:10001')

    def mount(self, role):
        volume = self.owned('volume', role + 'data')
        return f'type=volume,src={volume},dst={MOUNTS[role]},volume-nocopy'

    def create(self, role, values):
        config = container_env(role, values)
        ports = [f'127.0.0.1:{PORTS[self.slot][p]}:{c}' for p, c in BINDINGS[role].items()]
        tail = ('redis-server', '--save', '', '--appendonly', 'no') if role == 'redis' else ()
        security = ('--security-opt', 'no-new-privileges:true') if role == 'rustfs' else ()
        cid = self.cmd('create', '--pull=never', '--name', self.resource(role), *self.args, *security,
                       '--network', self.owned('network', 'net'), '--mount', self.mount(role),
                       *[a for p in ports for a in ('-p', p)], *[a for k in config for a in ('-e', k)],
                       IMAGES[role], *tail, env=clean_env(config)).decode().strip()
        require(re.fullmatch('[0-9a-f]{64}', cid), 'invalid container ID')
        return cid

    def check_container(self, role, cid):
        self.owned('container', role, cid)
        self.owned('network', 'net')
        self.owned('volume', role + 'data')
        expected = {f'{c}/tcp': [{'HostIp': '127.0.0.1', 'HostPort': str(PORTS[self.slot][p])}]
                    for p, c in BINDINGS[role].items()}
        mounts = self.field('container', cid, '.Mounts')
        require(self.field('container', cid, '.HostConfig.NetworkMode') == self.resource('net')
                and self.field('container', cid, '.HostConfig.PortBindings') == expected
                and len(mounts) == 1 and mounts[0]['Type'] == 'volume'
                and mounts[0]['Name'] == self.resource(role + 'data') and mounts[0]['Destination'] == MOUNTS[role],
                'container isolation settings mismatch')


class Frontend(SimpleHTTPRequestHandler):
    timeout = 8

    def do_GET(self):
        self.serve_spa(super().do_GET)

    def do_HEAD(self):
        self.serve_spa(super().do_HEAD)

    def serve_spa(self, serve):
        path = unquote(urlsplit(self.path).path)
        static = path.split('/')[1] in ('assets', 'examples', 'schema', 'api', 'actuator', 'internal')
        file = Path(self.translate_path(self.path)).resolve()
        if not file.is_relative_to(Path(self.directory).resolve()):
            return self.send_error(404)
        if not static and SPA.fullmatch(path) and not file.is_file():
            self.path = '/index.html'
        if path == '/':
            self.path = '/index.html'
        target = Path(self.translate_path(self.path)).resolve()
        if not target.is_relative_to(Path(self.directory).resolve()) or not target.is_file():
            return self.send_error(404)
        serve()

    def log_message(self, *_):
        pass


def http_probe(port, path, expected=None):
    with HTTP.open(f'http://127.0.0.1:{port}{path}', timeout=3) as response:
        return response.status == 200 and (expected is None or expected(json.load(response)))


def safe(probe):
    try:
        return bool(probe())
    except (Fail, OSError, ValueError, KeyError, TypeError, AttributeError, subprocess.TimeoutExpired):
        return False


PG_TCP = 'PGPASSWORD="$POSTGRES_PASSWORD" exec psql -X -h 127.0.0.1 -w -U dimlu -d dimlu'
PG_HEALTH = ('sh', '-ec', PG_TCP + ' -At -c "SELECT 1"')


def dependency_checks(slot, docker, ids):
    docker.check_container('pg', ids['pg'])
    docker.check_container('redis', ids['redis'])
    docker.check_container('rustfs', ids['rustfs'])
    return (safe(lambda: docker.cmd('exec', ids['pg'], *PG_HEALTH, timeout=6).strip() == b'1')
            and safe(lambda: docker.cmd('exec', ids['redis'], 'redis-cli', 'ping', timeout=6).strip() == b'PONG')
            and safe(lambda: http_probe(PORTS[slot]['rustfs'], '/health')))


def checks(slot, docker, ids):
    p = PORTS[slot]
    def exec_is(role, output, *args):
        docker.check_container(role, ids[role])
        return docker.cmd('exec', ids[role], *args, timeout=6).strip() == output
    return {
        'pg': safe(lambda: exec_is('pg', b'1', *PG_HEALTH)),
        'redis': safe(lambda: exec_is('redis', b'PONG', 'redis-cli', 'ping')),
        'rustfs': safe(lambda: http_probe(p['rustfs'], '/health')),
        'backend': safe(lambda: http_probe(p['backend'], '/actuator/health', lambda j: j.get('status') == 'UP')
                        and http_probe(p['backend'], '/internal/health', lambda j: j.get('data', {}).get('rustfsProbe') is True
                                       and j['data'].get('tenantContext') == identity(slot, 'tenant'))),
        'frontend': safe(lambda: http_probe(p['frontend'], '/')),
    }


def healthy(slot):
    path = RUNTIME / f'{slot}.json'
    require(path.resolve() == path and path.is_file(), f'no valid running record for {slot}')
    record = json.loads(path.read_text('utf-8'))
    require(record.get('ready') is True, f'{slot} supervisor is starting, stopping or unresolved')
    require(set(record['ids']) == set(IMAGES) and all(re.fullmatch('[0-9a-f]{64}', cid) for cid in record['ids'].values()),
            'unexpected slot container set')
    name(slot, record['run'], 'net')
    return checks(slot, SlotDocker(slot, record['run']), record['ids'])


def preflight(slot, run_id, live=False):
    if live:
        values = require_managed()
    require(JAR.is_file() and SCHEMA.is_file(), 'JAR or schema missing')
    if live:
        require(shutil.which('java', path=next((v for k, v in clean_env().items() if k.lower() == 'path'), '')),
                'Java executable not found on PATH')
    ports_free(PORTS[slot].values())
    docker = SlotDocker(slot, run_id)
    docker.check_images()
    modules = check_dist()
    docker.fresh()
    if not live:
        return modules
    return docker, values


def stop_children(docker, ids, backend):
    failed = []
    if backend and backend.poll() is None:
        try:
            backend.terminate()
            try:
                backend.wait(timeout=10)
            except subprocess.TimeoutExpired:
                backend.kill()
                backend.wait(timeout=10)
        except (OSError, subprocess.TimeoutExpired):
            failed.append('backend')
    for role, cid in reversed(tuple(ids.items())):
        try:
            docker.check_container(role, cid)
            if docker.field('container', cid, '.State.Running'):
                docker.cmd('stop', '--time', '10', cid, timeout=20)
            require(not docker.field('container', cid, '.State.Running'), 'container did not stop')
        except (Fail, OSError, ValueError, KeyError, TypeError, subprocess.TimeoutExpired):
            failed.append(role)
    require(not failed, 'could not verify stop of: ' + ', '.join(failed))


def up(slot):
    run_id = uuid4().hex[:12]
    docker, values = preflight(slot, run_id, live=True)
    ids, backend, thread = {}, None, None
    with lock(RUNTIME, slot), LoopbackServer(('127.0.0.1', PORTS[slot]['frontend']),
                                          partial(Frontend, directory=str(DIST))) as server:
        path = RUNTIME / f'{slot}.json'
        require(path.resolve() == path and not path.exists(), 'stale slot record; inspect without stopping any PID')
        def record(ready):
            write_json(path, {'run': run_id, 'ids': ids, 'ready': ready})
        record(False)
        try:
            print(f'{slot} starting dedicated run={run_id}', flush=True)
            docker.create_storage()
            for role in IMAGES:
                ids[role] = docker.create(role, values)
                record(False)
                docker.check_container(role, ids[role])
                docker.cmd('start', ids[role])
            pg = ids['pg']
            until = time.monotonic() + 45
            while not dependency_checks(slot, docker, ids):
                require(time.monotonic() < until, 'slot dependencies not ready')
                time.sleep(.5)
            docker.check_container('pg', pg)
            docker.cmd('exec', '-i', pg, 'sh', '-ec', PG_TCP + ' -v ON_ERROR_STOP=1', data=SCHEMA.read_bytes())
            backend = subprocess.Popen(['java', '-jar', str(JAR), '--spring.config.location=classpath:/application.yml'],
                                       env=clean_env(app_env(slot, values)), stdin=subprocess.DEVNULL,
                                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                                       **({'creationflags': subprocess.CREATE_NEW_PROCESS_GROUP} if sys.platform == 'win32'
                                          else {'start_new_session': True}))
            thread = Thread(target=server.serve_forever)
            thread.start()
            record(True)
            print(f'{slot} supervisor started; run={run_id}, use health before switch', flush=True)
            code = backend.wait()
            raise Fail(f'backend exited unexpectedly (exit {code})')
        except KeyboardInterrupt:
            pass
        finally:
            try:
                record(False)
            finally:
                try:
                    if thread and thread.is_alive():
                        server.shutdown()
                        thread.join()
                    server.server_close()
                finally:
                    stop_children(docker, ids, backend)
                    path.unlink(missing_ok=True)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=('plan', 'preflight', 'up', 'health'))
    parser.add_argument('slot', choices=SLOTS)
    args = parser.parse_args(argv)
    try:
        if args.command == 'plan':
            print(json.dumps({'slot': args.slot, 'bind': '127.0.0.1', 'ports': PORTS[args.slot], 'images': IMAGES}))
        elif args.command == 'preflight':
            modules = preflight(args.slot, '0' * 12)
            print(f'read-only prerequisites ready; frontend startup modules={modules}; managed inputs were not read')
        elif args.command == 'up':
            up(args.slot)
        else:
            result = healthy(args.slot)
            print(json.dumps(result))
            return 0 if all(result.values()) else 1
        return 0
    except (Fail, OSError, subprocess.TimeoutExpired, ValueError, KeyError, TypeError) as error:
        print(f'FAIL {args.command}: {error if isinstance(error, Fail) else type(error).__name__}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
