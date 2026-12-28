# #65 本机蓝绿模拟独立复核 RoleVerdict（QA）

- 任务：#65 本机蓝绿模拟实跑后独立运行验收（按 RUNBOOK.md §5）
- 交接：`outputs/prod-sim-runtime.local/supervisor-evidence.json`；supervisor 进程 o4RA4z 保活（未触碰）
- run：blue `fcc40af2de71`、green `f58a33a631ab`（两槽不同）
- 本轮只跑 Runbook §2 允许的 health/status + §3 已获授权的 switch/rollback + 只读 docker/netstat 探针；未停 supervisor、未碰 #80 主栈容器/卷、#65 资源、共享 QA/生产，未做漏洞复现

## verdict

**pass（局部：本机蓝绿模拟的隔离、健康、切流与回滚在真实容器 + 边缘下独立复验成立）**。这是**本机模拟**，不是生产放行证据；生产维持 **NO-GO**。Runbook §5 明确「实环境未运行前不签真实蓝绿 PASS」——本轮已实跑，故签局部 PASS，但不充当生产或真实蓝绿部署证据。

## blocking

无。

## 四项委托复核

| # | 委托项 | 判定 | 独立证据 |
|---|---|---|---|
| 1 | prodsim_slot.py health blue/green + prodsim_edge.py status | PASS | 我独立运行：`health blue`=`{"pg":true,"redis":true,"rustfs":true,"backend":true,"frontend":true}`、`health green` 同全 true（00-baseline-status.json / 01 / 02）。`edge status`=`{"active":"blue","previous":"green","switchedAt":"16:47:00.5Z"}`。边缘 `GET /`=200、`X-ProdSim-Active-Slot: blue`。与 supervisor-evidence 一致，但我用真实探针重取，非采信存档。 |
| 2 | 独立 switch green，edge 200+header=green，内部 health 404 | PASS | `prodsim_edge.py switch green`→`{"active":"green","previous":"blue","switchedAt":"16:50:59.7Z"}`；`GET /`=200 header=green（03-switch-green.json + curl -D）；`GET /internal/health`=404 不暴露。state 更新为 active=green/previous=blue。 |
| 3 | rollback 回 blue，重复探针 | PASS | `prodsim_edge.py rollback`→`{"active":"blue","previous":"green","switchedAt":"16:51:09.4Z"}`（04-rollback.json）；`GET /`=200 header=blue、`/internal/health`=404；两槽 health 重新全 true；最终 state 恢复 active=blue/previous=green，与交接一致。 |
| 4 | 两槽资源名/标签隔离、端口仅绑 127.0.0.1 | PASS | `docker ps --filter label=dev.dimlu.prodsim.run`：6 容器，blue=3（pg/redis/rustfs，run fcc40af2de71）、green=3（run f58a33a631ab），名字 `prod-sim-<slot>-<run>-<role>`。`docker inspect` 逐容器核对标签 `dev.dimlu.prodsim.run`/`dev.dimlu.prodsim.slot` 与名字/槽位一致，两 run id 不同。端口全 `127.0.0.1:21082–21085`（blue）/ `22082–22085`（green），无 0.0.0.0。JAR/前端/edge 监听（20080、21080/21081、22080/22081）netstat 均 `127.0.0.1` 绑定。 |

补充探针（Runbook §2 路由行为）：SPA 深链 `/editor/page/home`=200 text/html；缺失资产 `/assets/does-not-exist-xyz.js`=404；API 不存在 UUID=404 且 `Content-Type: application/json`、不回退 HTML。API 404 无 `X-Dimlu-E2E80` 头属正常——prod-sim 槽位是独立合成 run，非 #80 主栈。

## 受管值与隔离边界

- supervisor-evidence.json：`managedInputsGenerated=true`、`managedInputsPersisted=false`；扫描 `outputs/prod-sim-runtime.local/` 无四个受管键名（DIMLU_PG_PASSWORD / DIMLU_RUSTFS_ACCESS_KEY / DIMLU_RUSTFS_SECRET_KEY / DIMLU_P1_SIGNING_SECRET）落盘。我用 health/status/switch/rollback 均不读受管值（脚本 main 中仅 `up` 调 require_managed），本轮未接触四项 secret。
- #80 主栈 `dimlu-e2e80-ca970e0087c5-{pg,redis,rustfs}` 三容器仍 Up（38 分钟），未停止/修改；未清锁、未删卷、未盲重启。supervisor o4RA4z 未触碰。
- 我的操作只改 edge 状态文件（active-slot.json）两次并恢复到交接状态；证据只写 `outputs/qa-prodsim-65-*`。

## Advisory（不阻断）

1. health/status/switch/rollback 均由脚本自身产生 JSON 输出，我以 `tee` 存于 `outputs/qa-prodsim-65-local/`；Docker 只读命令输出为会话内联，未逐字落盘为独立文件，但结果已写入本裁决。
2. 缺失资产 404 的 Content-Type 为 text/html（edge 的错误页），Runbook §2 只要求「资产缺失仍应 404」，status 符合；API 404 正确返回 JSON，不回退 HTML。
3. 未测「无 active 时 503 / 上游失联 502」——需改状态文件或停槽，超出委托边界（不停止槽/supervisor），标未检查。
4. 蓝绿切换不复制数据、不发布/回滚 Draft/Release/Pointer（Runbook §3），两槽数据不同，本模拟不保证生产无损切流。

## 四态覆盖

- **检查过，无额外问题：** health 两槽全绿、edge status、switch green、rollback blue、边缘 header/内部 health 404、SPA/资产/API 路由行为、容器名/标签/run 隔离、127.0.0.1 绑定、受管值未落盘、#80 主栈未触碰。
- **已修并复检：** 无本轮修复项；切流后状态恢复一致。
- **发现未解决：** 无阻断项。advisory 四项见上。
- **未检查：** 无 active 503 / 上游失联 502、真实生产蓝绿、备份/异地/监控、漏洞复现——不在 #65 授权或模拟范围内。

## 证据路径（相对 D:/Projects/dimlu-ai）

- 本裁决：`outputs/qa-prodsim-65-RoleVerdict.md`
- QA 运行输出：`outputs/qa-prodsim-65-local/00-baseline-status.json`、`01-health-blue.json`、`02-health-green.json`、`03-switch-green.json`、`04-rollback.json`
- 交接证据：`outputs/prod-sim-runtime.local/supervisor-evidence.json`
- Runbook：`evidence/p1/production-readiness-20261202/bluegreen/RUNBOOK.md`
