import { execFileSync, spawn } from 'node:child_process';
import { createServer } from 'node:http';
import { mkdtempSync, readFileSync, utimesSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { describe, expect, it } from 'vitest';

const repoRoot = path.resolve(__dirname, '..');
const checker = path.join(repoRoot, 'dimlu-core/scripts/backup/check-backup-freshness.py');
const backupScript = path.join(repoRoot, 'dimlu-core/scripts/backup/scheduled-backup.sh');

function runChecker(dir: string, maxAge = 600): { code: number; json: any } {
  try {
    const out = execFileSync('python3', [checker, '--dir', dir, '--max-age', String(maxAge), '--json'], {
      encoding: 'utf8',
    });
    return { code: 0, json: JSON.parse(out) };
  } catch (e: any) {
    return { code: Number(e.status), json: JSON.parse(String(e.stdout)) };
  }
}

function fixture(): string {
  return mkdtempSync(path.join(tmpdir(), 'dimlu-backup-freshness-'));
}

function touch(file: string, ageSeconds: number) {
  const t = (Date.now() / 1000 - ageSeconds) * 1000;
  utimesSync(file, new Date(t), new Date(t));
}

describe('D-04 备份新鲜度告警', () => {
  it('新鲜备份（marker + PG dump + RustFS 快照均在窗口内）判 OK', () => {
    const dir = fixture();
    const marker = path.join(dir, '.last-success');
    const pg = path.join(dir, 'base-20261227T000000Z.dump');
    const rs = path.join(dir, 'rustfs-20261227T000000Z.tar.gz');
    writeFileSync(marker, '');
    writeFileSync(pg, 'PGDMP');
    writeFileSync(rs, 'tar');
    touch(marker, 60);
    touch(pg, 60);
    touch(rs, 60);

    const r = runChecker(dir, 600);
    expect(r.code).toBe(0);
    expect(r.json.ok).toBe(true);
    expect(r.json.reasons).toEqual([]);
  });

  it('marker 与产物超过窗口判 ALERT（退出 1）', () => {
    const dir = fixture();
    const marker = path.join(dir, '.last-success');
    const pg = path.join(dir, 'base-20261227T000000Z.dump');
    const rs = path.join(dir, 'rustfs-20261227T000000Z.tar.gz');
    writeFileSync(marker, '');
    writeFileSync(pg, 'PGDMP');
    writeFileSync(rs, 'tar');
    touch(marker, 3600);
    touch(pg, 3600);
    touch(rs, 3600);

    const r = runChecker(dir, 600);
    expect(r.code).toBe(1);
    expect(r.json.ok).toBe(false);
    expect(r.json.reasons).toEqual(
      expect.arrayContaining(['stale_success_marker', 'stale_pg_dump', 'stale_rustfs']),
    );
  });

  it('缺少成功锚点与产物时判 ALERT', () => {
    const dir = fixture();
    const r = runChecker(dir, 600);
    expect(r.code).toBe(1);
    expect(r.json.reasons).toEqual(
      expect.arrayContaining(['missing_success_marker', 'missing_pg_dump', 'missing_rustfs']),
    );
  });

  it('所有失败分支统一走 notify_failure（防回潮）', () => {
    const txt = readFileSync(backupScript, 'utf8');
    expect(txt).toContain('notify_failure() {');
    expect(txt).toContain('DIMLU_BACKUP_ALERT_WEBHOOK');
    const failures = txt.match(/notify_failure "/g) ?? [];
    expect(failures.length).toBeGreaterThanOrEqual(5);
    // FAILURE 日志只允许在 notify_failure 内统一发出（出现 1 次）
    expect(txt.match(/log FAILURE "/g) ?? []).toHaveLength(1);
  });

  it('webhook 收到失败 JSON 且投递失败不掩盖原失败', async () => {
    const received: string[] = [];
    const server = createServer((req, res) => {
      let body = '';
      req.on('data', (chunk) => (body += chunk));
      req.on('end', () => {
        received.push(body);
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end('{"ok":true}');
      });
    });
    await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
    const port = (server.address() as any).port;
    const dir = fixture();
    // 抽取 notify_failure 函数定义（从声明到空行后的下一个顶层语句）
    const txt = readFileSync(backupScript, 'utf8');
    const fn = txt.slice(txt.indexOf('notify_failure() {'), txt.indexOf('\n# 防重入'));
    // 异步 spawn：execFileSync 会阻塞 vitest worker 的事件循环，导致同进程 HTTP server 无法响应
    const runBash = (script: string) =>
      new Promise<number>((resolve, reject) => {
        const child = spawn('bash', ['-c', script], { stdio: ['ignore', 'pipe', 'pipe'] });
        child.on('error', reject);
        child.on('close', (code) => resolve(code ?? 1));
      });

    try {
      const script = [
        'set -Eeuo pipefail',
        `LOG_FILE='${path.join(dir, 'backup.log').replace(/\\/g, '/')}'`,
        'log() { printf "%s %s %s\\n" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$1" "$2" >> "$LOG_FILE"; }',
        'STAMP=20261227T000000Z',
        `DIMLU_BACKUP_ALERT_WEBHOOK='http://127.0.0.1:${port}'`,
        fn,
        'notify_failure "dump magic check failed" "bytes=42"',
      ].join('\n');
      expect(await runBash(script)).toBe(0);
      expect(received).toHaveLength(1);
      const payload = JSON.parse(received[0]);
      expect(payload.text).toContain('Dimlu backup FAILURE: dump magic check failed');
      expect(payload.text).toContain('stamp=20261227T000000Z');
      expect(payload.text).toContain('bytes=42');
      const log = readFileSync(path.join(dir, 'backup.log'), 'utf8');
      expect(log).toMatch(/FAILURE dump magic check failed stamp=20261227T000000Z bytes=42/);

      // 投递到不可达地址时，退出码仍为 0（原失败由调用方 exit 1 负责）
      const bad = script.replace(`http://127.0.0.1:${port}`, 'http://127.0.0.1:1');
      expect(await runBash(bad)).toBe(0);
      expect(readFileSync(path.join(dir, 'backup.log'), 'utf8')).toContain('alert webhook delivery failed');
    } finally {
      await new Promise<void>((resolve) => server.close(() => resolve()));
    }
  });
});
