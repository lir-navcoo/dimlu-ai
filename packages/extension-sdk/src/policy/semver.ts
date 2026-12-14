// 版本语义（P4-SPEC §7.5）：不引第三方依赖，固定形态、fail-closed。
// hostRange 示例 ">=0.1.0 <0.2.0"；sdkVersion 示例 "^0.1.0"；禁止 latest / * 浮动。
export interface Semver {
  major: number;
  minor: number;
  patch: number;
}
const STRICT = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;

export function parseSemver(value: string): Semver | null {
  if (typeof value !== 'string') return null;
  const match = STRICT.exec(value);
  if (!match) return null;
  const [major, minor, patch] = match.slice(1).map(Number);
  return { major, minor, patch };
}

export function isStrictSemver(value: string): boolean {
  return parseSemver(value) !== null;
}

export function formatSemver(v: Semver): string {
  return `${v.major}.${v.minor}.${v.patch}`;
}

export function compareSemver(a: Semver, b: Semver): number {
  return a.major - b.major || a.minor - b.minor || a.patch - b.patch;
}

interface Comparator {
  op: '>' | '>=' | '<' | '<=' | '=';
  version: Semver;
}

/**
 * 解析 semver range。只接受：exact、"^x.y.z"、一个或多个 ">=/>/<=/</=" 比较器（空格分隔）。
 * 任何 "*" / "latest" / "x" / 空串 / 未知符号立即拒绝（禁止 latest 浮动，P1 §0.2）。
 */
export function parseRange(range: string): Comparator[] | null {
  if (typeof range !== 'string' || !range.trim()) return null;
  const parts = range.trim().split(/\s+/);
  const out: Comparator[] = [];
  for (const part of parts) {
    if (part.startsWith('^')) {
      const base = parseSemver(part.slice(1));
      if (!base) return null;
      // 0.x 的破坏性变更落在 minor；>=1 落在 major。
      const upper: Semver =
        base.major === 0
          ? { major: 0, minor: base.minor + 1, patch: 0 }
          : { major: base.major + 1, minor: 0, patch: 0 };
      out.push({ op: '>=', version: base }, { op: '<', version: upper });
      continue;
    }
    const match = /^(>=|<=|>|<|=)?(.+)$/.exec(part);
    if (!match) return null;
    const version = parseSemver(match[2]);
    if (!version) return null;
    out.push({ op: (match[1] as Comparator['op']) || '=', version });
  }
  return out;
}

function testComparator(value: Semver, c: Comparator): boolean {
  const diff = compareSemver(value, c.version);
  switch (c.op) {
    case '>':
      return diff > 0;
    case '>=':
      return diff >= 0;
    case '<':
      return diff < 0;
    case '<=':
      return diff <= 0;
    case '=':
      return diff === 0;
  }
}

export function satisfiesRange(range: string, version: string): boolean {
  const comparators = parseRange(range);
  const parsed = parseSemver(version);
  if (!comparators || !parsed) return false;
  return comparators.every((c) => testComparator(parsed, c));
}

/**
 * 兼容矩阵硬规则（§7.5）：SDK 主版本与宿主主版本绑定。
 * 0.x 阶段 minor 即破坏性轴：宿主 0.1.x 只接受 SDK 0.1.x，SDK 0.2.x 必须拒绝。
 */
export function isCompatibleLine(hostVersion: string, sdkVersion: string): boolean {
  const host = parseSemver(hostVersion);
  const sdk = parseSemver(sdkVersion);
  if (!host || !sdk) return false;
  if (host.major === 0 || sdk.major === 0)
    return host.major === sdk.major && host.minor === sdk.minor;
  return host.major === sdk.major;
}
