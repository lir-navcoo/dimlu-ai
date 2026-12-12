"""AC-25 synthetic S3 backup, marker, and exact Spec §11.1 runner."""
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request
from xml.etree import ElementTree

from ac25_local import HTTP, clean_env, require, run, utc

BUCKET = 'ac25-drill'


def sha(data):
    return hashlib.sha256(data).hexdigest()


def save(path, data):
    with path.open('xb') as out:
        out.write(data if isinstance(data, bytes) else (json.dumps(data, indent=2) + '\n').encode())


class Store:
    def __init__(self, port, access, secret):
        self.base = f'http://127.0.0.1:{port}/{BUCKET}'
        self.config = f'user = "{access}:{secret}"\n'.encode('ascii')

    def request(self, method, suffix='', body_path=None):
        return run(['curl', '-q', '--config', '-', '--noproxy', '*', '--fail', '--silent', '--show-error',
                    '--max-time', '12', '--aws-sigv4', 'aws:amz:us-east-1:s3', '-X', method,
                    *(['--upload-file', str(body_path)] if body_path else []), self.base + suffix],
                   data=self.config)

    def keys(self):
        xml = ElementTree.fromstring(self.request('GET', '?list-type=2'))
        require(xml.findtext('{*}IsTruncated') == 'false', 'only a single synthetic S3 page is supported')
        return sorted(x.text for x in xml.findall('{*}Contents/{*}Key'))

    def anonymous_status(self, key):
        try:
            with HTTP.open(self.base + '/' + key, timeout=5) as response:
                return response.status
        except HTTPError as error:
            with error:
                return error.code


def api(base, method, path, expected, body=None, **headers):
    if body is not None:
        headers['Content-Type'] = 'application/json'
    req = Request(base + path, method=method, headers=headers,
                  data=None if body is None else json.dumps(body).encode())
    with HTTP.open(req, timeout=10) as response:
        result = json.load(response)
        require(response.status == expected and result.get('code') == 0, f'unexpected {method} {path}')
        return result['data']


def publish_marker(base, schema, run_id):
    schema['title'] = 'Synthetic post-base publication ' + run_id
    app_id = api(base, 'POST', '/api/v1/apps', 201, {'appKey': run_id, 'title': 'AC-25 synthetic'})['appId']
    path = '/api/v1/apps/' + app_id
    draft = api(base, 'PUT', path + '/draft', 200, {'schema': schema}, **{'If-Match': '"v1"'})
    revision = api(base, 'POST', path + '/revisions', 201, {'draftVersion': draft['version']})
    release = api(base, 'POST', path + '/releases', 201, {'revisionId': revision['revisionId']},
                  **{'Idempotency-Key': run_id})
    pointer = api(base, 'POST', path + '/pointer', 200, {'releaseId': release['releaseId'], 'expectedVersion': 1})
    return {'appId': app_id, 'revisionId': revision['revisionId'], 'releaseId': release['releaseId'],
            'releaseNo': release['releaseNo'], 'bundleKey': release['bundleKey'], 'draftHash': draft['documentHash'],
            'pointerVersion': pointer['version'], 'schema': schema}


def read_marker(base, marker):
    path = '/api/v1/apps/' + marker['appId']
    draft = api(base, 'GET', path + '/draft', 200)
    pointer = api(base, 'GET', path + '/pointer', 200)
    release_path = f"{path}/releases/{marker['releaseNo']}"
    release = api(base, 'GET', release_path, 200)
    bundle = api(base, 'GET', release_path + '/bundle', 200)['bundle']
    require((draft['version'], draft['documentHash'], draft['schema']) == (1, marker['draftHash'], marker['schema'])
            and (pointer['releaseId'], pointer['releaseNo'], pointer['version']) ==
            (marker['releaseId'], marker['releaseNo'], marker['pointerVersion'])
            and (release['releaseId'], release['bundleKey']) == (marker['releaseId'], marker['bundleKey'])
            and (bundle['schemaHash'], bundle['ir']) == (marker['draftHash'], marker['schema']),
            'restored marker, pointer or bundle mismatch')
    return {'draft': draft, 'pointer': pointer, 'release': release, 'bundle': bundle}


def full_spec(repo, evidence, base):
    spec = (repo / 'docs/specs/P1-SPEC.md').read_text(encoding='utf-8')
    section = re.search(r'^### 11\.1 .*?^### 11\.2 ', spec, re.M | re.S)
    require(section is not None, 'cannot find Spec §11.1 section')
    match = re.search(r"```bash\npython3 -E - <<'PY'\n(.*?)\nPY\n```", section.group(), re.S)
    require(match is not None, 'cannot extract exact §11.1 Python block')
    script = match.group(1).encode('utf-8') + b'\n'
    save(evidence / 'spec-11.1.py.txt', script)
    log_path = evidence / 'recovered-spec-11.1.log'
    with log_path.open('xb') as output:
        result = subprocess.run([sys.executable, '-E', '-'], input=script, cwd=repo,
                                env=clean_env() | {'DIMLU_E2E_BASE': base, 'NO_PROXY': '127.0.0.1'},
                                stdout=output, stderr=subprocess.STDOUT, timeout=120, check=False)
    lines = log_path.read_text(encoding='utf-8').strip().splitlines()
    require(result.returncode == 0 and lines and lines[-1].startswith('PASS: appKey='),
            'restored §11.1 did not pass; see recovered-spec-11.1.log')
    return sha(script)


def snapshot(store, marker_key, evidence):
    started = utc()
    keys = store.keys()
    require(re.fullmatch(r'bundles/[0-9a-f-]{36}/[0-9a-f]{64}\.json', marker_key)
            and keys == [marker_key], 'unexpected source bucket inventory')
    payload = store.request('GET', '/' + marker_key)
    save(evidence / 'rustfs-bundle.json', payload)
    saved = (evidence / 'rustfs-bundle.json').read_bytes()
    digest = sha(payload)
    require(bool(payload) and saved == payload and sha(saved) == digest,
            'local RustFS snapshot bytes or SHA-256 verification failed')
    completed = utc()
    manifest = {'sourceKeys': keys, 'objectKey': marker_key, 'bytes': len(payload),
                'sha256': digest, 'snapshotStartedUtc': started.isoformat(),
                'snapshotCompletedUtc': completed.isoformat(),
                'snapshotCompletedDefinition': 'source bucket inventory is exactly the marker object; GET bytes saved and re-read locally; non-empty size and SHA-256 verified'}
    save(evidence / 'rustfs-manifest.json', manifest)
    return manifest


def restore_bundle(store, evidence):
    store.request('PUT')
    before = store.keys()
    require(before == [], 'fresh RustFS target bucket is not empty')
    manifest = json.loads((evidence / 'rustfs-manifest.json').read_text(encoding='utf-8'))
    path = evidence / 'rustfs-bundle.json'
    payload = path.read_bytes()
    key = manifest['objectKey']
    require(re.fullmatch(r'bundles/[0-9a-f-]{36}/[0-9a-f]{64}\.json', key)
            and len(payload) == manifest['bytes'] and sha(payload) == manifest['sha256'], 'invalid RustFS backup')
    store.request('PUT', '/' + key, path)
    keys = store.keys()
    restored = store.request('GET', '/' + key)
    anonymous = store.anonymous_status(key)
    size, digest = len(restored), sha(restored)
    require(keys == [key] and restored == payload and size == manifest['bytes']
            and digest == manifest['sha256'] and anonymous == 403,
            'restored RustFS inventory, bytes, SHA-256 or expected anonymous 403 mismatch')
    restored_result = {'targetKeysBeforeRestore': before, 'targetKeysAfterRestore': keys,
        'objectKey': key, 'bytes': size, 'sha256': digest, 'anonymousGetStatus': anonymous,
        'sourceSnapshotCompletedUtc': manifest['snapshotCompletedUtc'],
        'targetRestoreVerifiedUtc': utc().isoformat(), 'sourceBytesExactMatch': True,
        'objectSha256MatchesManifest': True, 'objectBytesMatchManifest': True}
    save(evidence / 'rustfs-manifest-final.json', manifest | {'targetVerification': restored_result})
    save(evidence / 'rustfs-restored.json', restored_result)
    return restored_result
