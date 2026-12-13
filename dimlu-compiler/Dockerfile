# dimlu-compiler Docker 镜像（P3-SPEC §5.1 / ADR-0009：无状态编译 sidecar）
# 构建上下文 = 仓库根：
#   docker build -f dimlu-compiler/Dockerfile -t dimlu-compiler:0.1.0 .
# 基础镜像写死小版本（§0.2 版本锚定；tag 以 Docker Hub 实际存在为准，运维核实后如需替换只改此行）。
FROM node:22.23.4-slim

WORKDIR /app

# 第一层：仓库根依赖 —— 语义权威（packages/、src/materials）的传递依赖
# （react / @base-ui/react / lucide-react / platejs 等，§9 已知坑 1 的既定代价：只加载不渲染）。
COPY package.json package-lock.json ./
RUN npm ci --omit=dev

# 第二层：dimlu-compiler 独立依赖 —— sucrase 3.35.1 / ajv 8.20.0 / jsep 1.6.0 等精确 pin
# + 独立锁文件（§0.2 禁 ^ 浮动；§9 已知坑 2 防版本漂移）。
COPY dimlu-compiler/package.json dimlu-compiler/package-lock.json dimlu-compiler/
RUN cd dimlu-compiler && npm ci

# 语义权威源码 + 服务源码（不复制校验逻辑，§5.4/AC-14：dimlu-compiler 内无校验实现、无渲染器）。
COPY packages ./packages
COPY src ./src
COPY dimlu-compiler/src ./dimlu-compiler/src

USER node
WORKDIR /app/dimlu-compiler
EXPOSE 9100

# 容器内监听 0.0.0.0:9100（§5.1 内网端口，Nginx 不暴露、不发布宿主机）。
# 健康检查 GET /internal/compile/health（§5.3）；healthcheck 探测由 compose 侧执行（node fetch，镜像内不装 curl）。
CMD ["node", "--import", "./src/register.mjs", "--import", "tsx", "src/start.ts"]
