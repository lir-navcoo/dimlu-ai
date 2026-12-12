"""Shared, local-only boundaries for the blue/green simulation."""
import json
import os
import re
import socket
import subprocess
import tempfile
from contextlib import contextmanager
from http.server import ThreadingHTTPServer
from pathlib import Path
from urllib.request import HTTPRedirectHandler, ProxyHandler, build_opener

REPO = Path(__file__).resolve().parents[3]
RUNTIME = REPO / 'outputs/prod-sim-runtime.local'
LABEL = 'dev.dimlu.prodsim.run'
SLOT_LABEL = 'dev.dimlu.prodsim.slot'
SLOTS = ('blue', 'green')
EDGE_PORT = 20080
PORTS = {
    slot: dict(zip(('backend', 'frontend', 'pg', 'redis', 'rustfs', 'console'), range(base, base + 6)))
    for slot, base in zip(SLOTS, (21080, 22080))
}
MANAGED_KEYS = ('DIMLU_PG_PASSWORD', 'DIMLU_RUSTFS_ACCESS_KEY',
                'DIMLU_RUSTFS_SECRET_KEY', 'DIMLU_P1_SIGNING_SECRET')


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


HTTP = build_opener(ProxyHandler({}), NoRedirect())


class Fail(Exception):
    pass


def require(condition, message):
    if not condition:
        raise Fail(message)


def run(args, *, env=None, timeout=15, data=None):
    # Never include native stdout/stderr in failure messages: it can contain configuration.
    result = subprocess.run(args, env=env if env is not None else clean_env(), input=data,
                            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=timeout)
    require(result.returncode == 0, f'{Path(args[0]).name} command failed (exit {result.returncode})')
    return result.stdout


def name(slot, run_id, role):
    require(slot in SLOTS and re.fullmatch(r'[0-9a-f]{12}', run_id)
            and re.fullmatch(r'[a-z]+', role), 'invalid slot, run ID or role')
    return f'prod-sim-{slot}-{run_id}-{role}'


def require_managed(env=None):
    src = os.environ if env is None else env
    missing = [k for k in MANAGED_KEYS if not src.get(k, '').strip()]
    require(not missing, 'missing managed simulation input(s): ' + ', '.join(missing))
    return {k: src[k] for k in MANAGED_KEYS}


def clean_env(extra=None):
    keys = {'path', 'home', 'systemroot', 'windir', 'temp', 'tmp', 'userprofile', 'localappdata', 'appdata'}
    return {k: os.environ[k] for k in os.environ if k.lower() in keys} | (extra or {})


def docker_host():
    env = clean_env()
    context = run(['docker', 'context', 'show'], env=env).decode().strip()
    host = json.loads(run(['docker', 'context', 'inspect', context], env=env))[0]['Endpoints']['docker']['Host']
    require(re.fullmatch(r'npipe:////\./pipe/(dockerDesktopLinuxEngine|docker_engine)', host)
            or host in ('unix:///var/run/docker.sock',
                        (Path.home() / '.docker/desktop/docker.sock').as_uri().replace('file:', 'unix:', 1)),
            'only a supported local Docker socket is allowed')
    docker = ['docker', '--host', host]
    require(run(docker + ['info', '--format', '{{.OSType}}'], env=env).strip() == b'linux', 'Linux Docker required')
    return docker


def ports_free(ports):
    sockets = []
    try:
        for port in ports:
            sock = socket.socket()
            sockets.append(sock)
            try:
                if sys_platform_windows():
                    sock.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
                sock.bind(('127.0.0.1', port))
            except OSError as error:
                raise Fail(f'loopback port not free: {port}') from error
    finally:
        for sock in sockets:
            sock.close()


def sys_platform_windows():
    return os.name == 'nt'


class LoopbackServer(ThreadingHTTPServer):
    allow_reuse_address = False
    daemon_threads = False

    def server_bind(self):
        require(self.server_address[0] == '127.0.0.1', 'HTTP listener must use loopback')
        if sys_platform_windows():
            self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        super().server_bind()


@contextmanager
def lock(root, key):
    require(root.resolve() == root, 'runtime directory must not redirect')
    root.mkdir(mode=0o700, parents=True, exist_ok=True)
    marker = root / (key + '.lock')
    try:
        marker.mkdir(mode=0o700)
    except FileExistsError as error:
        raise Fail(f'{key} is locked; use the owning terminal, never kill a stale PID') from error
    try:
        yield
    finally:
        marker.rmdir()


def write_json(path, value):
    with tempfile.NamedTemporaryFile(mode='w', encoding='utf-8', dir=path.parent, delete=False) as out:
        tmp = Path(out.name)
        try:
            json.dump(value, out)
            out.write('\n')
        except BaseException:
            out.close()
            tmp.unlink()
            raise
    try:
        os.replace(tmp, path)
    finally:
        tmp.unlink(missing_ok=True)
