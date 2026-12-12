"""AC-25 local synthetic drill; run from the repository root with Python 3.10+.

Prerequisites: existing local PostgreSQL/RustFS/Redis images, Java 21 and built
Dimlu JAR, curl with AWS SigV4. Retains the uniquely named service containers,
backup volumes and logs; never deletes a persistent container, volume or DB.
Failures retain this run's resources for inspection and never reuse old targets.
"""
import argparse
import json
import re
import secrets
import sys
import time
from datetime import datetime, timezone
from pathlib import Path
from uuid import uuid4

from ac25_local import HTTP, PG, PGDATA, REDIS, RUSTFS, LocalDocker, app, require, run, utc, wait_for
from ac25_storage import BUCKET, Store, full_spec, publish_marker, read_marker, restore_bundle, save, sha, snapshot

REPO = Path(__file__).resolve().parents[3]
COUNTS = ' || chr(124) || '.join(f'(SELECT count(*) FROM {table})' for table in
                                  ('app', 'draft', 'revision', 'release', 'deployment_pointer'))
ARCHIVE = '/archive'
BASE = '/base'


def loopback_health(port):
    try:
        with HTTP.open(f'http://127.0.0.1:{port}/health', timeout=2) as resp:
            return json.load(resp)['status'] == 'ok'
    except OSError:
        return False


def postgres_ready(docker, container, recovered=False):
    def check():
        result = docker.exec(container, 'sh', '-ec',
                             'if pg_isready -q -h 127.0.0.1 -U dimlu -d dimlu; then echo ready; fi')
        if result.strip() != b'ready':
            return False
        return not recovered or docker.psql(container, 'SELECT pg_is_in_recovery()') == 'f'

    wait_for(check, 'PostgreSQL ready' + (' and promoted' if recovered else ''))


def storage(docker, role, creds):
    volume = docker.new_volume(role + '-data')
    docker.empty(volume)
    docker.helper({'/store': volume}, 'sh', '-ec', 'mkdir /store/rustfs0; chown -R 10001:10001 /store')
    name, port = docker.service(role, RUSTFS, 9000, {'/data': volume}, env=creds | {
        'RUSTFS_VOLUMES': '/data/rustfs0', 'RUSTFS_ADDRESS': '0.0.0.0:9000', 'RUSTFS_CONSOLE_ENABLE': 'false'})
    wait_for(lambda: loopback_health(port), f'{role} RustFS health')
    return name, port, Store(port, creds['RUSTFS_ACCESS_KEY'], creds['RUSTFS_SECRET_KEY'])


def redis(docker, role):
    volume = docker.new_volume(role + '-data')
    docker.empty(volume)
    name, port = docker.service(role, REDIS, 6379, {'/data': volume},
                                command=('redis-server', '--save', '', '--appendonly', 'no'))
    wait_for(lambda: docker.exec(name, 'sh', '-ec', 'redis-cli ping 2>/dev/null || :').strip() == b'PONG',
             f'{role} Redis ready')
    return name, port


def environment(pg, redis, rust, tenant, user, secret, creds, password):
    return {
        'DIMLU_PG_URL': f'jdbc:postgresql://127.0.0.1:{pg}/dimlu',
        'DIMLU_PG_USER': 'dimlu', 'DIMLU_PG_PASSWORD': password,
        'DIMLU_REDIS_URL': f'redis://127.0.0.1:{redis}',
        'DIMLU_RUSTFS_ENDPOINT': f'http://127.0.0.1:{rust}',
        'DIMLU_RUSTFS_BUCKET': BUCKET,
        'DIMLU_RUSTFS_ACCESS_KEY': creds['RUSTFS_ACCESS_KEY'],
        'DIMLU_RUSTFS_SECRET_KEY': creds['RUSTFS_SECRET_KEY'],
        'DIMLU_P1_TENANT_ID': tenant, 'DIMLU_P1_USER_ID': user, 'DIMLU_P1_SIGNING_SECRET': secret,
        # P0-A：演练内备份/恢复同一 kid，保证恢复后历史 bundle 验签不失效。
        'DIMLU_P1_SIGNING_ACTIVE_KID': 'drill-v1',
    }


def postgres_utc(value):
    # PostgreSQL may omit offset minutes and trim fractional seconds; normalize for Python 3.10.
    match = re.fullmatch(r'(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)(?:\.(\d{1,6}))?([+-]\d\d)(?::?(\d\d))?', value)
    require(match is not None, 'expected timezone-aware PostgreSQL ISO timestamp')
    stamp, fraction, offset_hour, offset_minute = match.groups()
    return datetime.fromisoformat(f"{stamp}.{(fraction or '').ljust(6, '0')}{offset_hour}:{offset_minute or '00'}").astimezone(timezone.utc)


def capture_archive(docker, name, archive, evidence):
    sample = docker.psql(name, f"WITH p AS MATERIALIZED (SELECT pg_create_restore_point('{docker.run_id}') AS lsn) "
                         "SELECT clock_timestamp(), lsn, pg_walfile_name(lsn) FROM p")
    recovery_point, lsn, segment = sample.split('|')
    require(re.fullmatch('[0-9A-F]{24}', segment) and re.fullmatch('[0-9A-F]+/[0-9A-F]+', lsn),
            'invalid named restore point WAL coordinates')
    save(evidence / 'wal-switch.txt', (docker.psql(name, 'SELECT pg_switch_wal()') + '\n').encode())

    def stats():
        row = docker.psql(name, 'SELECT archived_count, failed_count, coalesce(last_archived_wal, \'\'), '
                          'coalesce(last_archived_time::text, \'\') FROM pg_stat_archiver')
        archived, failed, last, stamp = row.split('|')
        require(int(failed) == 0, 'source WAL archiver failed')
        if last >= segment:
            return {'archived_count': int(archived), 'failed_count': int(failed),
                    'last_archived_wal': last, 'last_archived_time': stamp}

    save(evidence / 'archive-stats.json', wait_for(stats, f'WAL archive {segment}'))
    data = docker.helper({ARCHIVE: archive}, 'sh', '-ec',
                         'cd /archive; test -s "$1"; sha256sum [0-9A-F]*', 'verify', segment, readonly=(ARCHIVE,))
    save(evidence / 'archive.sha256', data)
    return postgres_utc(recovery_point), lsn, segment


def restore_postgres(docker, backup, archive, archive_checksums, evidence):
    target = docker.new_volume('target-pg-data')
    docker.empty(target)
    mounts = {BASE: backup, ARCHIVE: archive}
    verification = docker.helper({BASE: backup}, 'pg_verifybackup', BASE, readonly=(BASE,))
    save(evidence / 'pg-verifybackup.log', verification)
    # Copy only into an explicitly checked empty destination; source backup and WAL stay read-only.
    verified = docker.helper(mounts | {'/target': target}, 'sh', '-ec',
                             'cd /archive; sha256sum -c -; test -z "$(ls -A /target)"; '
                             'cp -a /base/. /target/; test ! -e /target/standby.signal; '
                             'test ! -e /target/recovery.signal; touch /target/recovery.signal; '
                             'chown -R postgres:postgres /target; chmod 700 /target',
                             readonly=(BASE, ARCHIVE), data=archive_checksums)
    save(evidence / 'restore-checksums.log', verified)
    return docker.service('target-pg', PG, 5432, {PGDATA: target, ARCHIVE: archive}, readonly=(ARCHIVE,),
                          command=('postgres', '-c', 'restore_command=cp /archive/%f %p',
                                   '-c', f'recovery_target_name={docker.run_id}',
                                   '-c', 'recovery_target_action=promote'))


def exercise(docker, evidence, jar):
    run_id = docker.run_id
    creds = {'RUSTFS_ACCESS_KEY': 'ac25' + secrets.token_hex(5), 'RUSTFS_SECRET_KEY': secrets.token_hex(24)}
    pg_env = {'POSTGRES_USER': 'dimlu', 'POSTGRES_DB': 'dimlu', 'POSTGRES_PASSWORD': secrets.token_hex(24)}
    tenant, user, signing = str(uuid4()), str(uuid4()), secrets.token_hex(32)
    archive = docker.new_volume('wal-archive')
    backup = docker.new_volume('base-backup')
    pg_data = docker.new_volume('source-pg-data')
    for volume in (archive, backup, pg_data):
        docker.empty(volume)
    docker.helper({ARCHIVE: archive}, 'sh', '-ec', 'chown postgres:postgres /archive; chmod 700 /archive')
    src_pg, src_pg_port = docker.service('source-pg', PG, 5432, {PGDATA: pg_data, ARCHIVE: archive}, env=pg_env,
        command=('postgres', '-c', 'wal_level=replica', '-c', 'archive_mode=on', '-c', 'archive_timeout=60s',
                 '-c', 'archive_command=test ! -e /archive/%f && cp %p /archive/%f'))
    postgres_ready(docker, src_pg)
    docker.exec(src_pg, 'sh', '-ec',
                'printf "host replication dimlu 0.0.0.0/0 scram-sha-256\\n" >> "$PGDATA/pg_hba.conf"; '
                'psql -X -v ON_ERROR_STOP=1 -U dimlu -d dimlu -c "SELECT pg_reload_conf()"')
    docker.psql(src_pg, schema=(REPO / 'dimlu-core/db/schema.sql').read_bytes())
    src_s3, src_s3_port, src_store = storage(docker, 'source-rustfs', creds)
    src_redis, redis_port = redis(docker, 'source-redis')
    save(evidence / 'source-endpoints.json', docker.endpoints(src_pg, src_s3, src_redis))

    before = docker.psql(src_pg, f'SELECT {COUNTS}')
    require(before == '0|0|0|0|0', 'pre-base source rows not empty')
    save(evidence / 'before-base-counts.txt', (before + '\n').encode())
    start = time.monotonic()
    base_result = docker.helper({BASE: backup}, 'pg_basebackup', '-h', src_pg, '-U', 'dimlu', '-D', BASE,
                                '-Fp', '-Xs', '--checkpoint=fast', '--progress', '--verbose',
                                network=True, env={'PGPASSWORD': pg_env['POSTGRES_PASSWORD']}, timeout=180)
    base_completed = utc()
    base_seconds = time.monotonic() - start
    save(evidence / 'pg-basebackup.log', base_result)
    verified = docker.helper({BASE: backup}, 'pg_verifybackup', BASE, readonly=(BASE,))
    save(evidence / 'base-verify-at-capture.log', verified)
    save(evidence / 'base-proof.json', {'baseBackupCompletedUtc': base_completed.isoformat(),
        'baseBackupSeconds': round(base_seconds, 3),
        'baseBackupSecondsIncludingVerification': round(time.monotonic() - start, 3),
        'verification': verified.decode().strip(), 'backupVolume': backup, 'archiveVolume': archive,
        'pgBasebackup': f'pg_basebackup -h {src_pg} -U dimlu -D /base -Fp -Xs --checkpoint=fast --progress --verbose',
        'jarSha256': sha(jar.read_bytes())})

    def app_env(pg, redis, rust):
        return environment(pg, redis, rust, tenant, user, signing, creds, pg_env['POSTGRES_PASSWORD'])

    print('Physical base backup verified; publishing unique post-base marker', flush=True)
    with app(jar, evidence / 'source-jar.log', app_env(src_pg_port, redis_port, src_s3_port)) as source_base:
        save(evidence / 'source-api-endpoint.json', {'baseUrl': source_base})
        schema = json.loads((REPO / 'dimlu-core/src/test/resources/fixtures/page-one.json').read_text(encoding='utf-8'))
        marker = publish_marker(source_base, schema, run_id)
        save(evidence / 'post-base-marker.json', marker)
        save(evidence / 'source-marker-readback.json', read_marker(source_base, marker))

    key = f"bundles/{tenant}/{marker['bundleKey']}.json"
    object_snapshot = snapshot(src_store, key, evidence)
    source_counts = docker.psql(src_pg, f'SELECT {COUNTS}')
    require(source_counts == '1|1|1|1|1', 'unexpected post-base source row counts')
    save(evidence / 'source-post-base-counts.txt', (source_counts + '\n').encode())
    point_sample, lsn, segment = capture_archive(docker, src_pg, archive, evidence)
    # The source JAR is already quiesced. Include infrastructure stops in RTO;
    # use the later, all-stopped wall-clock sample for conservative RPO.
    rto_start_mono, first_stop_utc = time.monotonic(), utc()
    for service in (src_pg, src_s3, src_redis):
        docker.stop(service)
    fault_mono, fault = time.monotonic(), utc()
    save(evidence / 'fault-window.json', {'restorePointSampleUtc': point_sample.isoformat(),
        'walRestorePoint': run_id, 'walLsn': lsn, 'walFile': segment,
        'faultSampleUtc': fault.isoformat(), 'faultSampleMonotonicSeconds': fault_mono,
        'rtoClockStartMonotonicSeconds': rto_start_mono, 'firstSourceStopStartedUtc': first_stop_utc.isoformat(),
        'allDedicatedSourceServicesStoppedUtc': fault.isoformat(),
        'rtoClockStart': 'rtoClockStartMonotonicSeconds, captured before the first dedicated infrastructure stop',
        'faultSampleDefinition': 'UTC sample immediately after all dedicated source services have stopped; conservative RPO boundary',
        'rtoIncludesSourceStopDuration': True,
        'model': 'source JAR quiesced; archived WAL and byte-verified object backup available; stop dedicated source services'})
    save(evidence / 'source-postgres.log', docker.logs(src_pg))

    print('Restoring from checked backups into new isolated targets', flush=True)
    target_pg, target_pg_port = restore_postgres(docker, backup, archive,
        (evidence / 'archive.sha256').read_bytes(), evidence)
    try:
        postgres_ready(docker, target_pg, recovered=True)
    finally:
        recovery_log = docker.logs(target_pg)
        save(evidence / 'recovery-postgres.log', recovery_log)
    point_log = re.search(rf'recovery stopping at restore point "{run_id}", time ([^\r\n]+)',
                          recovery_log.decode('utf-8', errors='replace'))
    require(f'restored log file "{segment}" from archive'.encode() in recovery_log
            and point_log and b'archive recovery complete' in recovery_log, 'named WAL replay not evidenced')
    # Use the timestamp in the replayed WAL record, not when the target replayed it.
    pg_replay_utc = postgres_utc(point_log.group(1).strip())
    object_snapshot_utc = datetime.fromisoformat(object_snapshot['snapshotCompletedUtc'])
    require(base_completed <= object_snapshot_utc <= pg_replay_utc <= point_sample <= first_stop_utc <= fault,
            'expected verified source object snapshot, then named WAL point, then fault')
    require((point_sample - pg_replay_utc).total_seconds() <= 2, 'WAL timestamp differs from source sample')
    joint = min(pg_replay_utc, object_snapshot_utc)
    state = docker.psql(target_pg, f'SELECT pg_is_in_recovery(), pg_last_wal_replay_lsn(), '
                        f"pg_last_wal_replay_lsn() >= '{lsn}'::pg_lsn, {COUNTS}; "
                        f"SELECT id, app_key FROM app WHERE app_key='{run_id}'")
    save(evidence / 'restored-post-base-sql.txt', (state + '\n').encode())
    rows = state.splitlines()
    require(len(rows) == 2 and rows[0].startswith('f|') and rows[0].endswith('|t|1|1|1|1|1')
            and rows[1] == f"{marker['appId']}|{run_id}", 'replayed marker or expected WAL LSN absent')
    pg_ready = utc()
    target_s3, target_s3_port, target_store = storage(docker, 'target-rustfs', creds)
    object_restore = restore_bundle(target_store, evidence)
    require(object_restore['objectKey'] == key and object_restore['sourceBytesExactMatch']
            and object_restore['objectSha256MatchesManifest'] and object_restore['objectBytesMatchManifest']
            and object_restore['sourceSnapshotCompletedUtc'] == object_snapshot['snapshotCompletedUtc'],
            'target RustFS verification does not match the source snapshot')
    target_redis, target_redis_port = redis(docker, 'target-redis')
    save(evidence / 'restored-endpoints.json', docker.endpoints(target_pg, target_s3, target_redis))
    with app(jar, evidence / 'restored-jar.log', app_env(target_pg_port, target_redis_port, target_s3_port)) as base:
        save(evidence / 'restored-api-endpoint.json', {'baseUrl': base})
        save(evidence / 'restored-marker-readback.json', read_marker(base, marker))
        spec_start = time.monotonic()
        script_sha = full_spec(REPO, evidence, base)
        done_mono = time.monotonic()
        done = utc()
        spec_seconds = done_mono - spec_start
        rto = done_mono - rto_start_mono
        rpo = (fault - joint).total_seconds()
        save(evidence / 'timing.json', {'jointPointUtc': joint.isoformat(), 'faultSampleUtc': fault.isoformat(),
            'conservativeJointPointDefinition': 'earlier of the replayed named WAL point and the source object snapshot; the source JAR was quiesced before both, and both backups were checked before the fault',
            'components': {'postgresql': {'replayedNamedRestorePointUtc': pg_replay_utc.isoformat(),
                'walRecordTimestampRaw': point_log.group(1).strip(), 'restorePointSampleUtc': point_sample.isoformat(),
                'walLsn': lsn, 'walFile': segment, 'evidence': 'recovery-postgres.log + restored-post-base-sql.txt'},
                'rustfsObject': {'snapshotStartedUtc': object_snapshot['snapshotStartedUtc'],
                    'snapshotCompletedUtc': object_snapshot_utc.isoformat(), 'objectKey': key,
                    'targetRestoreVerifiedUtc': object_restore['targetRestoreVerifiedUtc'],
                    'bytes': object_snapshot['bytes'], 'sha256': object_snapshot['sha256'],
                    'evidence': 'rustfs-manifest.json + rustfs-restored.json'}},
            'rpoCalculation': 'faultSampleUtc - min(components.postgresql.replayedNamedRestorePointUtc, components.rustfsObject.snapshotCompletedUtc)',
            'faultSourceStopStartedUtc': first_stop_utc.isoformat(), 'allSourceServicesStoppedUtc': fault.isoformat(),
            'faultSampleMonotonicSeconds': fault_mono, 'targetPostgresVerifiedUtc': pg_ready.isoformat(),
            'recoveredAndSpecPassedUtc': done.isoformat(), 'spec11_1Log': 'recovered-spec-11.1.log',
            'rpoSeconds': round(rpo, 3), 'rtoSeconds': round(rto, 3), 'spec11_1Seconds': round(spec_seconds, 3),
            'rtoStartMonotonicSeconds': rto_start_mono, 'rtoEndMonotonicSeconds': done_mono,
            'rtoClockStart': 'before the first dedicated source infrastructure stop; includes those stops, restoration and complete §11.1 validation',
            'rtoClockEnd': 'immediately after the exact Spec §11.1 runner returns PASS',
            'specBlockSha256': script_sha, 'rpoTargetSeconds': 300, 'rtoTargetSeconds': 1800})
    for service in (target_pg, target_s3, target_redis):
        docker.stop(service)
    require(0 <= rpo <= 300 and rto <= 1800, 'measured recovery missed Spec objectives')
    print(f'PASS AC-25 isolated drill: RPO={rpo:.3f}s RTO={rto:.3f}s; evidence={evidence}', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=Path, default=REPO / 'dimlu-core/target/dimlu-core.jar')
    args = parser.parse_args()
    jar = args.jar.resolve()
    require(jar.is_file(), 'build dimlu-core/target/dimlu-core.jar first')
    require((REPO / 'evidence/p1').is_dir(), 'existing evidence/p1 directory required')
    require(b'--aws-sigv4' in run(['curl', '-q', '--help', 'all']), 'curl with AWS SigV4 required')
    run_id = 'ac25-' + secrets.token_hex(6)
    evidence = REPO / 'evidence/p1' / (run_id + '-drill')
    evidence.mkdir(mode=0o700, exist_ok=False)
    print(f'AC-25 run {run_id}; evidence={evidence}', flush=True)
    docker = LocalDocker(run_id)
    docker.network()
    exercise(docker, evidence, jar)


if __name__ == '__main__':
    try:
        main()
    except Exception as error:
        sys.exit(f'FAIL AC-25: {error}')
