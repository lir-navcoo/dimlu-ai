"""Local regression only: temporary files, ephemeral loopback HTTP and a mocked Docker CLI."""
from contextlib import ExitStack, contextmanager
from functools import partial
from http.server import BaseHTTPRequestHandler
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread
import unittest
from unittest.mock import patch
from urllib.error import HTTPError
from urllib.request import Request
from uuid import UUID

import prodsim_common as common
import prodsim_edge as edge
import prodsim_slot as slot


@contextmanager
def server(handler):
    with common.LoopbackServer(('127.0.0.1', 0), handler) as httpd:
        worker = Thread(target=httpd.serve_forever, kwargs={'poll_interval': .05})
        worker.start()
        try:
            yield httpd.server_port
        finally:
            httpd.shutdown()
            worker.join(timeout=5)


def api(label):
    class API(BaseHTTPRequestHandler):
        def do_GET(self):
            self.respond()

        def do_PUT(self):
            self.respond(self.rfile.read(int(self.headers['Content-Length'])))

        def respond(self, body=None):
            payload = label.encode() + b':NOT_FOUND:' + (body or self.path.encode())
            self.send_response(404)
            self.send_header('Content-Type', 'application/json')
            self.send_header('ETag', '"synthetic-etag"')
            self.send_header('Content-Length', str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)

        def log_message(self, *_):
            pass
    return API


def request(port, path, method='GET', data=None):
    try:
        result = common.HTTP.open(Request(f'http://127.0.0.1:{port}{path}', method=method, data=data), timeout=4)
    except HTTPError as error:
        result = error
    with result:
        return result.status, result.headers, result.read()


class Configuration(unittest.TestCase):
    def test_isolated_mapping_and_env(self):
        values = {key: f'fixture-{i}' for i, key in enumerate(common.MANAGED_KEYS)}
        ids = set()
        for color in common.SLOTS:
            p = common.PORTS[color]
            env = slot.app_env(color, values)
            self.assertEqual(env['DIMLU_PG_URL'], f'jdbc:postgresql://127.0.0.1:{p["pg"]}/dimlu')
            self.assertEqual(env['DIMLU_REDIS_URL'], f'redis://127.0.0.1:{p["redis"]}')
            self.assertEqual(env['DIMLU_RUSTFS_ENDPOINT'], f'http://127.0.0.1:{p["rustfs"]}')
            self.assertEqual(env['DIMLU_RUSTFS_BUCKET'], f'prod-sim-{color}-bundles')
            self.assertEqual(env['SERVER_ADDRESS'], '127.0.0.1')
            self.assertEqual(env['DIMLU_SERVER_PORT'], str(p['backend']))
            for role in ('tenant', 'user'):
                value = env[f'DIMLU_P1_{role.upper()}_ID']
                self.assertEqual(value, slot.identity(color, role))
                ids.add(UUID(value))
        self.assertEqual(len(ids), 4)
        self.assertEqual(slot.container_env('pg', values), {'POSTGRES_USER': 'dimlu', 'POSTGRES_DB': 'dimlu',
                         'POSTGRES_PASSWORD': values['DIMLU_PG_PASSWORD'], 'TZ': 'UTC'})
        rust = slot.container_env('rustfs', values)
        self.assertEqual(rust, {'RUSTFS_VOLUMES': '/data/rustfs0', 'RUSTFS_ADDRESS': '0.0.0.0:9000',
                         'RUSTFS_CONSOLE_ADDRESS': '0.0.0.0:9001', 'RUSTFS_CONSOLE_ENABLE': 'true',
                         'RUSTFS_OBS_LOGGER_LEVEL': 'info', 'RUSTFS_ACCESS_KEY': values['DIMLU_RUSTFS_ACCESS_KEY'],
                         'RUSTFS_SECRET_KEY': values['DIMLU_RUSTFS_SECRET_KEY']})
        self.assertEqual(slot.container_env('redis', values), {})
        with patch.object(common.os, 'environ', values | {'PATH': 'fixture-path', 'DOCKER_HOST': 'ignored'}):
            self.assertEqual(common.clean_env(rust), {'PATH': 'fixture-path'} | rust)

    def test_missing_inputs_fail_before_any_port_or_docker_operations(self):
        for omitted in (*common.MANAGED_KEYS, None):
            values = {key: 'test-fixture' for key in common.MANAGED_KEYS if omitted and key != omitted}
            with (patch.object(common.os, 'environ', values), patch.object(slot, 'ports_free') as ports,
                  patch.object(slot, 'SlotDocker') as docker, patch.object(slot, 'check_dist') as dist):
                with self.assertRaisesRegex(common.Fail, omitted or 'missing managed simulation input'):
                    slot.preflight('blue', '1' * 12, live=True)
                ports.assert_not_called()
                docker.assert_not_called()
                dist.assert_not_called()

    def test_read_only_preflight_has_no_managed_input_or_docker_write(self):
        with (patch.object(slot, 'require_managed') as require_managed, patch.object(slot, 'JAR') as jar,
              patch.object(slot, 'SCHEMA') as schema, patch.object(slot, 'ports_free') as ports,
              patch.object(slot, 'SlotDocker') as docker, patch.object(slot, 'check_dist', return_value=2)):
            jar.is_file.return_value = schema.is_file.return_value = True
            self.assertEqual(slot.preflight('blue', '0' * 12), 2)
            require_managed.assert_not_called()
            ports.assert_called_once()
            self.assertEqual([call[0] for call in docker.return_value.method_calls], ['check_images', 'fresh'])

    def test_guards_reject_foreign_labels_and_collisions(self):
        run_id = '1' * 12
        with patch.object(slot, 'docker_host', return_value=['mock-docker']):
            docker = slot.SlotDocker('blue', run_id)
        with patch.object(docker, 'field', return_value={common.LABEL: run_id, common.SLOT_LABEL: 'green'}):
            with self.assertRaisesRegex(common.Fail, 'unowned container'):
                docker.owned('container', 'pg', '2' * 64)
        with patch.object(docker, 'cmd', return_value=docker.resource('net').encode()) as cmd:
            with self.assertRaisesRegex(common.Fail, 'name collision'):
                docker.fresh()
            self.assertEqual(cmd.call_args.args[:2], ('network', 'ls'))

    def test_independent_health_checks(self):
        with (patch.object(slot, 'http_probe', return_value=True) as http,
              patch.object(slot, 'SlotDocker') as factory):
            docker = factory.return_value
            ids = {'pg': 'p', 'redis': 'r', 'rustfs': 's'}
            docker.cmd.side_effect = (b'1\n', b'WRONG\n')
            self.assertEqual(slot.checks('green', docker, ids), {'pg': True, 'redis': False,
                             'rustfs': True, 'backend': True, 'frontend': True})
            self.assertEqual(docker.cmd.call_args_list[0].args, ('exec', 'p', *slot.PG_HEALTH))
            self.assertEqual(docker.cmd.call_args_list[1].args, ('exec', 'r', 'redis-cli', 'ping'))
            self.assertEqual([call.args[1] for call in http.call_args_list],
                             ['/health', '/actuator/health', '/internal/health', '/'])


class BuildAndRouting(unittest.TestCase):
    def test_entry_graph_not_global_flag_search(self):
        with TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            assets = root / 'assets'
            assets.mkdir()
            (root / 'canvas-runtime.html').write_text('<html></html>', encoding='utf-8')
            (root / 'index.html').write_text('<link rel="modulepreload" href="/assets/stray.js">'
                '<script src="/assets/start.js" type="module"></script>', encoding='utf-8')
            enabled = 'var env={BASE_URL:"/",VITE_DIMLU_SERVER_DRAFT:"1"}; const flag=env?.["VITE_DIMLU_SERVER_DRAFT"];'
            (assets / 'stray.js').write_text(enabled, encoding='utf-8')
            (assets / 'start.js').write_text('import{run as r}from"./business.js";r();import("./stray.js");', encoding='utf-8')
            business = assets / 'business.js'
            with patch.object(slot, 'DIST', root):
                for content in ('var env={}; const flag=env?.["VITE_DIMLU_SERVER_DRAFT"];', enabled.replace(':"1"', ':"0"')):
                    business.write_text(content, encoding='utf-8')
                    with self.assertRaisesRegex(common.Fail, 'does not prove'):
                        slot.check_dist()
                business.write_text(enabled, encoding='utf-8')
                self.assertEqual(slot.check_dist(), 2)
                (assets / 'start.js').write_text('document.getElementById(`startup-status`);'
                                                'load(()=>import(`./main-business.js`));', encoding='utf-8')
                lazy = assets / 'main-business.js'
                lazy.write_text(enabled.replace('"1"', '`1`'), encoding='utf-8')
                self.assertEqual(slot.check_dist(), 2)
                lazy.unlink()
                with self.assertRaisesRegex(common.Fail, 'business.js'):
                    slot.check_dist()

    def test_api_spa_snapshot_switch_and_rollback(self):
        with TemporaryDirectory() as tmp, ExitStack() as stack:
            root = Path(tmp).resolve()
            ports = {}
            for color in common.SLOTS:
                dist = root / color
                dist.mkdir()
                (dist / 'index.html').write_text(color + ':index', encoding='utf-8')
                (dist / 'assets').mkdir()
                (dist / 'assets/app.js').write_text(color + ':asset', encoding='utf-8')
                ports[color] = {'frontend': stack.enter_context(server(partial(slot.Frontend, directory=str(dist)))),
                                'backend': stack.enter_context(server(api(color)))}
            stack.enter_context(patch.object(edge, 'PORTS', ports))
            stack.enter_context(patch.object(edge, 'STATE', root / 'state.json'))
            health = stack.enter_context(patch.object(edge, 'healthy', return_value={'pg': True, 'backend': True}))
            port = stack.enter_context(server(edge.Router))
            self.assertEqual(request(port, '/')[0], 503)
            self.assertEqual(edge.activate('blue')['active'], 'blue')
            status, hdr, body = request(port, '/api/v1/apps/missing?probe=1')
            self.assertEqual((status, hdr['X-ProdSim-Active-Slot'], hdr['ETag'], body),
                             (404, 'blue', '"synthetic-etag"', b'blue:NOT_FOUND:/api/v1/apps/missing?probe=1'))
            body = request(port, '/api/v1/drafts', method='PUT', data=b'fixture')[2]
            self.assertEqual(body, b'blue:NOT_FOUND:fixture')
            self.assertEqual(request(port, '/demo/workbench/page')[2], b'blue:index')
            status, hdr, body = request(port, '/demo/editor/page', method='HEAD')
            self.assertEqual((status, hdr['Content-Length'], body), (200, '10', b''))
            self.assertEqual(request(port, '/assets/app.js')[2], b'blue:asset')
            for path in ('/assets/missing.js', '/assets/missing', '/missing.png', '/internal/health'):
                self.assertEqual(request(port, path)[0], 404)
            health.return_value = {'pg': False}
            before = edge.STATE.read_bytes()
            with self.assertRaisesRegex(common.Fail, 'pg'):
                edge.activate('green')
            self.assertEqual(edge.STATE.read_bytes(), before)
            health.return_value = {'pg': True}
            self.assertEqual(edge.activate('green')['active'], 'green')
            self.assertEqual(request(port, '/demo/workbench/page')[2], b'green:index')
            with patch.object(edge, 'read_state', side_effect=({'active': 'green'}, {'active': 'blue'})) as read:
                status, hdr, body = request(port, '/api/v1/probe')
                self.assertEqual((status, hdr['X-ProdSim-Active-Slot'], body),
                                 (404, 'green', b'green:NOT_FOUND:/api/v1/probe'))
                read.assert_called_once()
            health.return_value = {'pg': False}
            with self.assertRaisesRegex(common.Fail, 'pg'):
                edge.activate()
            self.assertEqual(edge.read_state()['active'], 'green')
            health.return_value = {'pg': True}
            self.assertEqual(edge.activate()['active'], 'blue')
            self.assertEqual(request(port, '/demo/workbench/page')[2], b'blue:index')


if __name__ == '__main__':
    unittest.main(verbosity=2)
