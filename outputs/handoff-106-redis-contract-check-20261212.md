# #106 Redis bundle 缓存契约只读核对（2026-12-12）

执行：贝洛奇（后端工程师）｜性质：只读核对，未改任何文件、配置、测试、门禁或阈值。

## 总判定

契约 `P1-SPEC.md:43` 要求「workbench bundle 读取 P95 ≤ 200ms（命中缓存）」且「bundle 走 Redis 缓存，key 含 tenant_id」，但当前代码**没有任何 Redis 缓存读取路径**：`ReleaseService.bundle()` 第 128 行直接 `store.get(objectKey)` 走 RustFS GetObject。Redis 仅有依赖与配置（`pom.xml:59`、`application.yml:16-19`、`docker-compose.yml:23-33`），全仓 `RedisTemplate / RedisConfig / @Cacheable` 零命中。`ReleaseController.java:84-85` 的 `Cache-Control: public,max-age=60` 是 HTTP 缓存，不是 Redis，不得充当证据。`P1-SPEC.md:630` 把 Redis bundle 缓存列入范围，属未落地项。

## Q1 键设计与归属

**建议 key**：`bundle:{tenant_id}:{bundle_key}`，value 为 `bundles.toJson(bundle)` 完整序列化字节。tenant_id 段取自 `TenantContext.tenantId()`（`TenantContext.java:20-26`），绝不取请求参数。bundle 内容寻址且不可变（`P1-SPEC.md:487/269`），以 bundle_key 为段天然避免 release 切换/指针变更导致陈值；读链已先由 `get(appId,releaseNo)` 拿到 bundleKey 与 schemaHash（`ReleaseService.java:126`），可直接拼 key。

**不跨租户**：`TenantInterceptor.java:31` 从 env 注入 tenant，`TenantLineConfig.java:31-48` 对所有 release 查询注入 tenant_id，异租户解析出不同 release（或 404），key 必不同；无 context 时 `TenantContext.java:22-24` 抛异常，从源头拒绝裸访问。

**当前差距**：`ReleaseService.java:125-132` 全程无 Redis GET/SET；第 127 行 `bundles/{TenantId}/{bundleKey}.json` 是 RustFS 对象 key（同写入侧第 96 行），不是 Redis key。「缓存 key 含 tenant_id」当前无可核对的实现载体，200ms 命中门限目前不可测、不可签。

## Q2 坏值与失败降级

守住 fail-fast 与租户隔离（`P1-SPEC.md:489/607`、`§6.3:463`）：签名/schemaHash 不符 → 422，不渲染不重试不静默放行；RustFS 失败 → 503，不降级本地盘。

1. 命中路径：Redis GET → `fromJson` → **仍执行 `bundles.verify(bundle, release.schemaHash())`**（现状 `ReleaseService.java:130`、`BundleBuilder.java:85-106` 已实现；加缓存后必须在 HIT 分支保留，不得因命中跳过）。
2. 坏值（反序列化抛错见 `BundleBuilder.java:121-123`，或 verify 失败）：DEL 精确 key → 回源 RustFS → 重新 fromJson+verify → **仅校验通过后写回 Redis**；绝不写回未校验/损坏字节；回源值同样失败则 422 返回。`fromJson` 用 `.path()` 宽松取值（`BundleBuilder.java:110-120`），缺字段不抛错但 verify 会拦空签名，写回前建议加结构门禁。
3. Redis 不可用/超时（`application.yml:18-19`：connect 2s、read 3s）：记降级事件 + 结构化 warn，绕过缓存直读 RustFS 并照常 verify；Redis 是优化层不是事实源，不可因 Redis 挂返回 500（与 RustFS 挂返回 503 区分）。Redis GET 预算建议压到远低于 200ms（如 50ms 级）；总预算仍受 `P1-SPEC.md:339` Controller 8s 约束。重试边界：GET 只读可有限重试，写缓存不重试，签名失败零重试。

## Q3 P95 验证方案

**未实测，不得签达标。** `outputs/e2e81/network/bundle-direct-read-diagnostic.json:2-13` 的 P95=45.7ms（10 预热+30 样本、nearest-rank）是 RustFS 直读诊断，该文件第 13 行与 `outputs/qa-monaco-81-RoleVerdict.md:37-38` 已自述「NOT a Redis HIT」「未验证，不宣称通过」，不得冒充缓存命中。Cache-Control 头、暖请求、浏览器缓存同样不算。

可执行口径：落地 Redis HIT 路径 → 起真实 redis 容器 + 后端 + 一条已发布 release → 对目标 `{tenant_id, bundle_key}` 预热并确认 HIT（服务端加 `bundle.cache.hit/miss` 计数器或测试态响应头 `X-Bundle-Cache: HIT`，用 `redis-cli EXISTS/MONITOR` 或 RustFS 探针确认该次未发生 GetObject）→ 仅统计 hit=true 样本 → 10 预热 + ≥200（理想 ≥1000）次 GET /bundle，单并发与真实并发各一轮 → 服务端在 bundle() 方法外沿计时（走 HTTP 需注明含网络开销）→ nearest-rank 算 P95，同时报 P50/min/max/样本数/HIT 数 → 落 JSON 证据（显式标注 Redis HIT + 命中证明）→ 断言 HIT 样本 P95 ≤ 200ms。**拿到带 HIT 证明的证据前，`P1-SPEC.md:43` 的 200ms 一律记 NOT VERIFIED。**

## 裁决（RoleVerdict）

- verdict: **fail**（缓存契约未实现；P95 无 HIT 证据，禁止签达标。这是只读核对结论，非要求改代码）
- blocking:
  1. bundle 未走 Redis 缓存 / key 不含 tenant_id — 证据 `ReleaseService.java:125-132` 无 Redis 调用，仅 `store.get`；全仓无 RedisTemplate/@Cacheable — 期望：实现含 tenant_id 的命中路径并保留 verify
  2. P95 ≤ 200ms（命中缓存）无证据 — 证据 `bundle-direct-read-diagnostic.json:9/13` 为直读且自述非 HIT；`qa-monaco-81-RoleVerdict.md:37` 记未验证 — 期望：带 HIT 证明的实测报告，否则 NOT VERIFIED
- advisory:
  1. 缓存为实现优化层，Redis 故障直读 RustFS 且日志可观测；签名/schemaHash 校验只增不减
  2. 是否本期补做 Redis 缓存或走主理人契约例外，属范围/取舍决策，核对方不单方改契约也不擅自开工

## 未闭合

Redis 缓存实现与否需主理人/团队决策；补齐前 P95 项保持 **NOT VERIFIED**。生产放行维持 **NO-GO**。
