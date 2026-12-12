package dev.dimlu.core.storage.infra;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.storage.domain.CapabilitySnapshot;

/** AC-19：匿名 GetObject 成功时必须判定私有性失败，required 能力不健康。 */
class S3CapabilityProbeTest {

    @Test
    void ac19AnonymousReadSuccessMakesProbeUnhealthy() throws Exception {
        byte[] payload = "dimlu-probe".getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            if ("HEAD".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Content-Length", Integer.toString(payload.length));
                exchange.sendResponseHeaders(200, -1);
            } else if ("PUT".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(200, -1);
            } else {
                exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
                exchange.sendResponseHeaders(200, payload.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(payload);
                }
            }
            exchange.close();
        });
        server.start();
        try {
            DimluProperties props = new DimluProperties();
            props.setTenantId(UUID.randomUUID());
            props.setUserId(UUID.randomUUID());
            props.setSigningSecret("test-signing-secret-abcdefghijklmnop");
            DimluProperties.Storage storage = props.getStorage();
            storage.setEndpoint("http://127.0.0.1:" + server.getAddress().getPort());
            storage.setAccessKey("test-access");
            storage.setSecretKey("test-secret");
            storage.setBucket("dimlu-test");
            storage.setPathStyle(true);
            storage.setConnectTimeoutMs(2000);
            storage.setReadTimeoutMs(3000);
            storage.setMaxRetries(0);

            CapabilitySnapshot snapshot = new S3CapabilityProbe(props).probe();
            assertFalse(snapshot.supported("AnonymousGetDenied"));
            assertTrue(snapshot.unsupportedRequired().contains("AnonymousGetDenied"));
            assertFalse(snapshot.healthy());
        } finally {
            server.stop(0);
        }
    }
}
