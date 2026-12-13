package dev.dimlu.core;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

/**
 * node 编译服务 mock（P3 联调用，一次性 127.0.0.1 随机端口）：
 * 按 HttpServer 最长前缀匹配，/internal/compile/health 与 /internal/compile 各自命中。
 * 只用于单测验证 Java 侧双模式与 fail-closed；QA 用真 sidecar 验收。
 */
public final class MockCompilerServer implements AutoCloseable {

    public static final ObjectMapper MAPPER = new ObjectMapper();

    public final AtomicInteger compileHits = new AtomicInteger();
    public final AtomicInteger healthHits = new AtomicInteger();
    /** 最近一次 /internal/compile 请求体（供断言请求契约 {document}）。 */
    public volatile String lastCompileBody;

    private final HttpServer server;

    public MockCompilerServer(HttpHandler compileHandler, HttpHandler healthHandler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/compile/health", exchange -> {
            healthHits.incrementAndGet();
            healthHandler.handle(exchange);
        });
        server.createContext("/internal/compile", exchange -> {
            compileHits.incrementAndGet();
            lastCompileBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            compileHandler.handle(exchange);
        });
        server.start();
    }

    public int port() { return server.getAddress().getPort(); }

    public String baseUrl() { return "http://127.0.0.1:" + port(); }

    @Override public void close() { server.stop(0); }

    /** 固定状态码 + JSON 体响应。 */
    public static HttpHandler json(int status, String body) {
        return exchange -> respond(exchange, status, body);
    }

    public static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) { out.write(bytes); }
    }

    public static JsonNode loadFixture(String name) throws IOException {
        try (InputStream in = MockCompilerServer.class.getResourceAsStream("/fixtures/" + name)) {
            return MAPPER.readTree(in);
        }
    }
}
