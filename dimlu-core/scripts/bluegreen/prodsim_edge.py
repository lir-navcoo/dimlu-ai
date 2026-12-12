"""Local edge: plan/start/status, switch <blue|green>, rollback. Stop in owning terminal."""
import argparse
import json
import sys
from datetime import datetime, timezone
from http.client import HTTPException
from http.server import BaseHTTPRequestHandler
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import Request

from prodsim_common import EDGE_PORT, HTTP, PORTS, RUNTIME, SLOTS, Fail, LoopbackServer, lock, ports_free, require, write_json
from prodsim_slot import healthy

STATE = RUNTIME / 'active-slot.json'
HOP = {'connection', 'keep-alive', 'proxy-authenticate', 'proxy-authorization', 'te',
       'trailer', 'transfer-encoding', 'upgrade', 'proxy-connection', 'content-length',
       'x-prodsim-active-slot'}


def read_state():
    require(STATE.resolve() == STATE, 'edge state path must not redirect')
    if not STATE.exists():
        return {'active': None, 'previous': None}
    data = json.loads(STATE.read_text('utf-8'))
    require(data.get('active') in SLOTS and data.get('previous') in (*SLOTS, None), 'invalid edge state')
    return data


def headers(items, excluded=()):
    connection = {token.strip().lower() for k, value in items if k.lower() == 'connection'
                  for token in value.split(',')}
    omit = HOP | connection | set(excluded)
    return [(k, v) for k, v in items if k.lower() not in omit]


class Router(BaseHTTPRequestHandler):
    timeout = 8

    def forward(self):
        try:
            target = urlsplit(self.path)
            require(self.path.startswith('/') and not self.path.startswith('//')
                    and not target.scheme and not target.netloc and not target.fragment, 'invalid request target')
            require(not self.headers.get_all('Transfer-Encoding'), 'unsupported body encoding')
            lengths = self.headers.get_all('Content-Length') or ['0']
            require(len(lengths) == 1 and lengths[0].isascii() and lengths[0].isdigit(), 'invalid content length')
            size = int(lengths[0])
            require(size <= 16 * 1024 * 1024, 'body exceeds local edge limit')
        except (Fail, ValueError):
            return self.send_error(400)
        try:
            slot = read_state()['active']  # Snapshot exactly once per request, before reading the body.
            if slot is None:
                return self.send_error(503)
            api = target.path == '/api/v1' or target.path.startswith('/api/v1/')
            if not api and self.command not in ('GET', 'HEAD'):
                return self.send_error(405)
            if target.path.split('/')[1] in ('internal', 'actuator'):
                return self.send_error(404)
            port = PORTS[slot]['backend' if api else 'frontend']
            body = self.rfile.read(size) if size else None
            if size and len(body) != size:
                return self.send_error(400)
            request = Request(f'http://127.0.0.1:{port}{self.path}', data=body, method=self.command,
                              headers=dict(headers(list(self.headers.items()), ('host', 'expect'))))
            try:
                response = HTTP.open(request, timeout=10)
            except HTTPError as error:
                response = error  # Forward backend error status, headers and body unchanged.
            with response:
                status = response.code
                payload = response.read() if self.command != 'HEAD' else b''
                upstream_length = response.headers.get('Content-Length', '')
                fields = headers(list(response.headers.items()), ('server', 'date', 'cache-control'))
        except (Fail, OSError, ValueError, HTTPException):
            return self.send_error(502)
        self.send_response(status)
        for k, v in fields:
            self.send_header(k, v)
        self.send_header('X-ProdSim-Active-Slot', slot)
        self.send_header('Cache-Control', 'no-store')
        if status not in (204, 304):
            if self.command != 'HEAD' or upstream_length.isdigit():
                length = upstream_length if self.command == 'HEAD' else str(len(payload))
                self.send_header('Content-Length', length)
        self.end_headers()
        if self.command != 'HEAD':
            self.wfile.write(payload)

    do_GET = do_HEAD = do_POST = do_PUT = do_PATCH = do_DELETE = do_OPTIONS = forward

    def log_message(self, *_):
        pass


def activate(slot=None):
    with lock(STATE.parent, 'switch'):
        before = read_state()
        target = slot if slot is not None else before['previous']
        require(target in SLOTS, 'no valid target slot')
        result = healthy(target)
        require(result and all(result.values()), 'target unhealthy: ' + ', '.join(k for k, v in result.items() if not v))
        if before['active'] != target:
            write_json(STATE, {'active': target, 'previous': before['active'],
                               'switchedAt': datetime.now(timezone.utc).isoformat()})
        return read_state()


def start():
    with LoopbackServer(('127.0.0.1', EDGE_PORT), Router) as server:
        print(f'edge listening on 127.0.0.1:{EDGE_PORT}; Ctrl+C to stop', flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=('plan', 'preflight', 'start', 'status', 'switch', 'rollback'))
    parser.add_argument('slot', nargs='?', choices=SLOTS)
    args = parser.parse_args(argv)
    if (args.command == 'switch') != (args.slot is not None):
        parser.error('only switch takes a slot (required)')
    try:
        if args.command == 'plan':
            print(json.dumps({'bind': f'127.0.0.1:{EDGE_PORT}', 'apiPrefix': '/api/v1',
                              'upstreams': {s: {k: PORTS[s][k] for k in ('backend', 'frontend')} for s in SLOTS}}))
        elif args.command == 'preflight':
            ports_free((EDGE_PORT,))
            print('edge loopback port available; no listener started')
        elif args.command == 'start':
            start()
        elif args.command == 'status':
            state = read_state()
            print(json.dumps(state))
            return 0 if state['active'] else 1
        else:
            print(json.dumps(activate(args.slot)))
        return 0
    except (Fail, OSError, ValueError, KeyError, TypeError) as error:
        print(f'FAIL {args.command}: {error if isinstance(error, Fail) else type(error).__name__}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
