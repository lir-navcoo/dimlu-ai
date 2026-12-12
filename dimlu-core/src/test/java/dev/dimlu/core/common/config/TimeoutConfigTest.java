package dev.dimlu.core.common.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import dev.dimlu.core.release.infra.StructuralCompileGate;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.storage.infra.S3CapabilityProbe;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;

/** AC-23：验证超时配置被 Spring 绑定，并用本地慢响应证明 S3 调用确实被超时终止。 */
@SpringBootTest
@ActiveProfiles("test")
class TimeoutConfigTest {

    @Autowired Environment env;
    @Autowired DimluProperties props;

    @Test
    void ac23ProductionTimeoutConfigIsBound() {
        assertEquals(3000, Integer.parseInt(env.getProperty("spring.datasource.hikari.connection-timeout")));
        assertEquals(3, Integer.parseInt(env.getProperty("mybatis-plus.configuration.default-statement-timeout")));
        assertEquals(2000, props.getStorage().getConnectTimeoutMs());
        assertEquals(3000, props.getStorage().getReadTimeoutMs());
        assertEquals(2, props.getStorage().getMaxRetries());
        assertEquals("structural", props.getCompile().getMode());
    }

    @Test
    void ac23PgConnectionTimeoutAbortsUnreachableHost() {
        HikariConfig cfg = new HikariConfig();
        cfg.setPoolName("ac23-timeout-test");
        cfg.setJdbcUrl("jdbc:postgresql://10.255.255.1:5432/none?connectTimeout=200");
        cfg.setUsername("ac23");
        cfg.setPassword("ac23");
        cfg.setMaximumPoolSize(1);
        cfg.setConnectionTimeout(500);
        cfg.setValidationTimeout(250);
        cfg.setInitializationFailTimeout(-1);

        long start = System.nanoTime();
        try (HikariDataSource ds = new HikariDataSource(cfg)) {
            Exception failure = assertThrows(Exception.class, ds::getConnection);
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            assertNotNull(failure);
            assertTrue(elapsedMs < 2000, "PG connection was not bounded by timeout: " + elapsedMs + "ms");
        }
    }

    @Test
    void ac23S3ReadTimeoutAbortsSlowCall() throws Exception {
        HttpServer server = slowServer(600);
        server.start();
        try {
            DimluProperties testProps = new DimluProperties();
            testProps.setTenantId(UUID.randomUUID());
            testProps.setUserId(UUID.randomUUID());
            testProps.setSigningSecret("test-signing-secret-abcdefghijklmnop");
            DimluProperties.Storage storage = testProps.getStorage();
            storage.setEndpoint("http://127.0.0.1:" + server.getAddress().getPort());
            storage.setAccessKey("test-access");
            storage.setSecretKey("test-secret");
            storage.setBucket("dimlu-test");
            storage.setPathStyle(true);
            storage.setConnectTimeoutMs(100);
            storage.setReadTimeoutMs(150);
            storage.setMaxRetries(0);

            long start = System.nanoTime();
            Exception failure = assertThrows(Exception.class, () -> {
                try (S3Client client = new S3CapabilityProbe(testProps).client()) {
                    client.headObject(HeadObjectRequest.builder()
                            .bucket("dimlu-test").key("probe/timeout").build());
                }
            });
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            assertNotNull(failure);
            assertTrue(elapsedMs < 1500, "slow S3 call was not bounded by configured timeout: " + elapsedMs + "ms");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void ac23StructuralCompileStaysWithinThreeSeconds() throws Exception {
        JsonNode document;
        try (InputStream in = getClass().getResourceAsStream("/fixtures/page-one.json")) {
            document = new ObjectMapper().readTree(in);
        }
        StructuralCompileGate gate = new StructuralCompileGate(new StructuralValidator());
        long start = System.nanoTime();
        var result = gate.compile(document);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertEquals(StructuralValidator.IR_FORMAT, result.irFormat());
        assertTrue(elapsedMs < 3000, "P1 structural compile exceeded 3s budget: " + elapsedMs + "ms");
    }

    private static HttpServer slowServer(long delayMs) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        return server;
    }
}
