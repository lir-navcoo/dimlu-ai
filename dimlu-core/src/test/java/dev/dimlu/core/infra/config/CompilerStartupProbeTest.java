package dev.dimlu.core.infra.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;

import dev.dimlu.core.MockCompilerServer;
import dev.dimlu.core.common.config.DimluProperties;

/**
 * 编译服务启动探测（P3-SPEC §6.1/AC-03）：成败两向 + 重试 3 次 + COMPILER_PROBE 日志语义。
 */
class CompilerStartupProbeTest {

    private static DimluProperties props(String baseUrl) {
        DimluProperties props = new DimluProperties();
        props.getCompile().setMode("node");
        props.getCompile().setCompilerUrl(baseUrl);
        props.getCompile().setConnectTimeoutMs(1000);
        props.getCompile().setReadTimeoutMs(3000);
        return props;
    }

    @Test
    void probePassesWhenHealthReportsOkAndWhitelistedVersion() throws Exception {
        try (MockCompilerServer server = new MockCompilerServer(MockCompilerServer.json(200, "{}"),
                MockCompilerServer.json(200,
                        "{\"status\":\"ok\",\"compilerVersion\":\"node-0.1.0\"}"))) {
            new CompilerStartupProbe(props(server.baseUrl()))
                    .run(null);
            assertEquals(1, server.healthHits.get());
        }
    }

    @Test
    void probeFailsAfterThreeAttemptsOnWrongVersion() throws Exception {
        AtomicInteger responses = new AtomicInteger();
        try (MockCompilerServer server = new MockCompilerServer(MockCompilerServer.json(200, "{}"),
                exchange -> {
                    responses.incrementAndGet();
                    MockCompilerServer.respond(exchange, 200,
                            "{\"status\":\"ok\",\"compilerVersion\":\"node-0.2.0\"}");
                })) {
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> new CompilerStartupProbe(props(server.baseUrl())).run(null));
            assertCompilerProbe(ex);
            assertEquals(3, responses.get());
            assertTrue(ex.getMessage().contains("node-0.2.0"), "actual should carry body snippet");
        }
    }

    @Test
    void probeFailsAfterThreeAttemptsOnServerError() throws Exception {
        try (MockCompilerServer server = new MockCompilerServer(MockCompilerServer.json(200, "{}"),
                (HttpExchange exchange) -> MockCompilerServer.respond(exchange, 503, "unavailable"))) {
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> new CompilerStartupProbe(props(server.baseUrl())).run(null));
            assertCompilerProbe(ex);
            assertEquals(3, server.healthHits.get());
        }
    }

    @Test
    void probeFailsFastWhenEndpointUnreachable() throws Exception {
        int deadPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            deadPort = socket.getLocalPort();
        }
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> new CompilerStartupProbe(props("http://127.0.0.1:" + deadPort)).run(null));
        assertCompilerProbe(ex);
        assertTrue(ex.getMessage().contains("connect/io failure"), "actual: " + ex.getMessage());
    }

    private static void assertCompilerProbe(IllegalStateException ex) {
        assertTrue(ex.getMessage().startsWith("COMPILER_PROBE "), "message: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("\"ok\":false"), "message: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("expected"), "message: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("actual"), "message: " + ex.getMessage());
    }
}
