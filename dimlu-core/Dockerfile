# dimlu-core 镜像（P1 单 JAR 控制面 + P2/P3 同 JAR 交付）
# 构建上下文 = dimlu-core/：
#   docker compose build dimlu-core    （或 docker build dimlu-core/）
# 基础镜像版本锚定（docs/deployment.md §0.2 禁 latest/浮动 tag）：
#   构建：maven:3.9-eclipse-temurin-21  运行：eclipse-temurin:21-jre
#   运行侧只带 JRE，不含 Maven/源码，攻击面最小。
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# 先只拷 pom 利用层缓存；依赖经 BuildKit cache mount（~/.m2），
# 首次构建需访问 Maven Central，之后走本地缓存不再外联。
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline || true

# 再拷源码做真正构建；-DskipTests：测试由 CI/QA 门禁负责，镜像构建不重复跑。
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B package -DskipTests \
    && cp target/dimlu-core.jar /dimlu-core.jar

FROM eclipse-temurin:21-jre
WORKDIR /app

# 非 root 运行（对齐 dimlu-compiler USER node 的纪律）
USER 10001
COPY --from=build --chown=10001:10001 /dimlu-core.jar /app/dimlu-core.jar

EXPOSE 8080
# JVM 容器感知（Java 10+ 默认 UseContainerSupport），内存上限由 compose 侧约束。
ENTRYPOINT ["java", "-jar", "/app/dimlu-core.jar"]
