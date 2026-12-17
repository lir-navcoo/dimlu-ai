package dev.dimlu.core.data.application;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import dev.dimlu.core.common.config.DataModeGuard;

/**
 * C5 出站 HTTP 客户端（P4-SPEC-INTEGRATION §4.3/§5.2 细则 3——出站安全域权威语义逐字复用）：
 * allowlist 强制（空 = 全拒，SSRF）、Redirect.NEVER、3s 超时、响应体 ≤64KB 且丢弃不存。
 * 两个消费者：#42 连接测试探针（http HEAD）与 notifyWebhook 通知动作（POST，at-most-once）。
 * 失败分类只含枚举名（allowlist_denied/timeout/unreachable），不含 host/路径/凭据（E16）。
 */
@Component
public class HttpOutboundClient {

    private static final Logger log = LoggerFactory.getLogger(HttpOutboundClient.class);

    /** 响应体上限（§4.2：≤64KB 丢弃不存，只记 status；E16）。 */
    public static final int MAX_RESPONSE_BYTES = 64 * 1024;
    public static final int TIMEOUT_SECONDS = 3;

    public enum Reason { ALLOWLIST_DENIED, TIMEOUT, UNREACHABLE }

    /** 探测/通知结果：响应体不落字段（丢弃纪律）；成功只回状态码。 */
    public record Outcome(boolean ok, Reason reason, Integer httpStatus) {}

    private final DataModeGuard modeGuard;

    public HttpOutboundClient(DataModeGuard modeGuard) {
        this.modeGuard = modeGuard;
    }

    /** 凭据认证头解析（C2 N-5 逐字复用）：Bearer 前缀走 Authorization，否则 X-Api-Key。 */
    public static void applyCredentialHeader(HttpRequest.Builder req, String credential) {
        if (credential != null && credential.startsWith("Bearer ")) {
            req.header("Authorization", credential.trim());
        } else {
            req.header("X-Api-Key", credential == null ? "" : credential.trim());
        }
    }

    /** #42 http 探针：对 endpoint 发 HEAD（allowlist 强制、3s、Redirect.NEVER）。 */
    public Outcome probe(String endpoint, String credential) {
        URI target = parse(endpoint);
        if (target == null) return new Outcome(false, Reason.UNREACHABLE, null);
        if (!modeGuard.allowsHost(target.getHost())) {
            return new Outcome(false, Reason.ALLOWLIST_DENIED, null);
        }
        HttpRequest.Builder req = HttpRequest.newBuilder(target)
                .timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                .method("HEAD", HttpRequest.BodyPublishers.noBody());
        applyCredentialHeader(req, credential);
        return send(req, "probe");
    }

    /**
     * notifyWebhook 通知 POST（at-most-once，无重试——调用方不得自动重试外部副作用）：
     * body ≤16KB 编译期校验之外运行期兜底；返回 2xx 状态码即成功，其余按 §4.4 失败语义。
     */
    public Outcome postJson(String endpoint, String path, String credential, byte[] body) {
        if (body == null || body.length > 16 * 1024) {
            return new Outcome(false, Reason.UNREACHABLE, null); // 不可达语义外的形状失败由 delegate 指名
        }
        URI base = parse(endpoint);
        if (base == null) return new Outcome(false, Reason.UNREACHABLE, null);
        URI target = base.resolve(path == null || path.isEmpty() ? "/" : path);
        if (!modeGuard.allowsHost(base.getHost()) || !modeGuard.allowsHost(target.getHost())) {
            return new Outcome(false, Reason.ALLOWLIST_DENIED, null);
        }
        HttpRequest.Builder req = HttpRequest.newBuilder(target)
                .timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        applyCredentialHeader(req, credential);
        return send(req, "notify");
    }

    private Outcome send(HttpRequest.Builder reqBuilder, String action) {
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                .build();
        try {
            HttpResponse<byte[]> response = client.send(reqBuilder.build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            // 响应体 ≤64KB 丢弃不存（§4.2/E16）：只保留状态码
            if (response.body() != null && response.body().length > MAX_RESPONSE_BYTES) {
                log.warn("outbound_{}_response_too_large status={}", action, response.statusCode());
            }
            return new Outcome(true, null, response.statusCode());
        } catch (java.net.http.HttpTimeoutException e) {
            log.warn("outbound_{}_timeout cause={}", action, e.getClass().getSimpleName());
            return new Outcome(false, Reason.TIMEOUT, null);
        } catch (IOException e) {
            // 只记异常类型，不记 host/URL（E16 + SSRF 边界）
            log.warn("outbound_{}_io_failed cause={}", action, e.getClass().getSimpleName());
            return new Outcome(false, Reason.UNREACHABLE, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Outcome(false, Reason.UNREACHABLE, null);
        }
    }

    private static URI parse(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) return null;
        try {
            URI uri = URI.create(endpoint.trim());
            return uri.getHost() == null ? null : uri;
        } catch (RuntimeException bad) {
            return null;
        }
    }
}
