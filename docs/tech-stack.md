# Dimlu 技术栈清单

- 日期：2026-11-29
- 状态：随决策更新；新增或变更技术栈须先写 ADR
- 决策依据：ADR-0001（已被取代）、ADR-0002（Java 架构）、ADR-0003（基础设施与草稿）

## 一、已确定 · 现有代码在用

| 层 | 技术 | 证据 |
|---|---|---|
| 语言 | TypeScript 5.9 | `package.json` |
| UI | React 19 + react-dom 19 | `package.json` |
| 构建 | Vite 8 + @vitejs/plugin-react | `package.json` / `vite.config.ts` |
| 样式 | Tailwind CSS 4 + tailwind-merge + clsx | `package.json` |
| 组件基础 | @base-ui/react 1.9 | `package.json` |
| 图标 | lucide-react | `package.json` |
| 富文本 | Plate（platejs 53） | `package.json` / `src/materials/rich-text.tsx` |
| 代码编辑器 | Monaco 0.57 | `package.json` / `src/ui/monaco.ts` |
| 校验 | AJV 8（JSON Schema） | `package.json` / `packages/schema` |
| 表达式 | jsep | `package.json` / `packages/runtime/expression.ts` |
| 页面代码转译 | sucrase 3.35 | `package.json` / `src/code/compiler.ts` |
| 测试 | Vitest 5 + Testing Library + jsdom | `package.json` / `vite.config.ts` |
| 格式化 | Prettier 3.9 | `package.json` |

## 二、已确定 · 架构决策（尚未落地）

| 层 | 技术 | 决策来源 |
|---|---|---|
| 后端语言 | Java | ADR-0002 |
| 后端框架 | Spring Cloud 技术栈（BOM 管依赖），初期单 JAR、无注册中心 | ADR-0003 |
| 治理组件 | 按需渐进启用（注册中心/配置中心/网关/熔断/分布式事务） | ADR-0003 |
| ORM | MyBatis-Plus | ADR-0003 |
| 流程引擎 | Flowable（嵌入式，含 DMN；最终选型待拍板 vs Camunda 7） | ADR-0002 |
| 权限 | Spring Security + jcasbin | ADR-0002 |
| 规则 | Flowable DMN 优先，Drools 后置留接口 | ADR-0002 |
| 数据库 | PostgreSQL | ADR-0002 |
| 缓存/队列 | Redis | ADR-0002 |
| 对象存储 | RustFS（S3 兼容，替代 MinIO） | ADR-0003 |
| 网关/部署 | Nginx/Caddy + Docker Compose | ADR-0002 |
| 编译门禁 | Node 无状态服务，复用 `@dimlu/compiler` | ADR-0002 |
| 草稿存储 | 服务端 PostgreSQL（浏览器降级为离线缓存） | ADR-0003 |
| 发布模型 | Draft → Revision → Release → Pointer | ADR-0002 |
| 前端路由 | appId 前置 + mode（editor/workbench/preview/admin） | `docs/routing-plan.md` |
| 微前端 | 只做路由级边界，不远程加载 | ADR-0002 |
| 运行方式 | 浏览器 CSR，无 SSR | ADR-0002 |
| 开源协议 | Apache-2.0 | `LICENSE` |

## 三、待确认

| 议题 | 建议 | 决策来源 |
|---|---|---|
| 流程引擎最终选型 | Flowable（有 Camunda 7 积累才改） | ADR-0002 标注不可逆 |
| 数据库迁移工具 | Flyway（或 Liquibase） | ADR-0003 提及待定 |
| 后端测试栈 | JUnit 5 + Mockito + Testcontainers | 未写入 ADR |
| CI/CD | GitHub Actions + 容器镜像构建 | 未写入 ADR |
| 可观测 | request_id + 结构化日志起步，OTel 后置 | ADR-0002 已定起步方式 |

## 四、明确不用

- Spring Cloud 治理组件（现阶段） —— 注册中心、配置中心、网关服务、熔断、分布式事务
- 远程微前端加载（qiankun / module-federation）
- SSR
- MinIO（由 RustFS 替代）
- JPA / Hibernate（由 MyBatis-Plus 替代）
- 浏览器 localStorage 作权威草稿存储（由服务端替代）
