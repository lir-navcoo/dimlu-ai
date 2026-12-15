package dev.dimlu.core.flow.application;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import dev.dimlu.core.auth.application.TokenGenerator;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.flow.domain.FlowWebhook;
import dev.dimlu.core.flow.port.FlowWebhookRepository;

/**
 * Webhook 凭据治理（P4-SPEC-ORCHESTRATION §8.2 / #31–33）：secret 治理逐字复用 C7 先例
 * （ADR-0010）——32 字节 CSPRNG、sha256 单向入库、明文仅在创建/轮换响应出现一次、
 * 轮换即时生效、删除软删（deleted_at）。日志只含 hookId/flowId，不含 secret 明文或 hash（E16）。
 */
@Service
public class FlowWebhookService {

    private static final Logger log = LoggerFactory.getLogger(FlowWebhookService.class);
    private static final int SECRET_BYTES = 32;
    private static final int NAME_MAX = 64;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final FlowWebhookRepository hooks;
    private final FlowTriggerService triggers;

    public FlowWebhookService(FlowWebhookRepository hooks, FlowTriggerService triggers) {
        this.hooks = hooks;
        this.triggers = triggers;
    }

    public record CreatedHook(UUID id, String flowId, String name, String secret, Instant createdAt) {}

    /** #32：201 {id, secret}（明文仅此一次）；flowId 须指向 active release 中 webhook 触发流程（422）。 */
    public CreatedHook create(UUID appId, String flowId, String name) {
        if (name == null || name.isBlank()) {
            throw invalid("name must not be blank");
        }
        String trimmed = name.trim();
        if (trimmed.length() > NAME_MAX) {
            throw invalid("name must be within 64 characters");
        }
        // 触发前提：flow 在 active release 且 trigger.type=webhook（§4.1 双角色澄清）
        triggers.activeFlowOr404(appId, flowId, "webhook");
        UUID id = UUID.randomUUID();
        String secret = randomSecret();
        FlowWebhook stored = hooks.insert(new FlowWebhook(id, TenantContext.tenantId(), appId,
                flowId, trimmed, TokenGenerator.sha256Hex(secret), true, TenantContext.userId(),
                Instant.now(), Instant.now(), null, null));
        log.info("flow_hook_created hookId={} flowId={} createdBy={}", stored.id(), flowId,
                TenantContext.subjectOrNull());
        return new CreatedHook(stored.id(), flowId, trimmed, secret, stored.createdAt());
    }

    public record ListedHook(UUID id, String flowId, String name, boolean enabled,
                             Instant createdAt, Instant lastRotatedAt) {}

    /** #31：分页（无 secret——列表与详情任何端点永不返回 hash 或明文）。 */
    public dev.dimlu.core.common.api.PageResult<ListedHook> list(UUID appId, long page, int limit) {
        UUID tenantId = TenantContext.tenantId();
        List<ListedHook> items = hooks.listByApp(tenantId, appId, limit, (page - 1) * limit)
                .stream().map(h -> new ListedHook(h.id(), h.flowId(), h.name(), h.enabled(),
                        h.createdAt(), h.lastRotatedAt())).toList();
        return dev.dimlu.core.common.api.PageResult.of(items, hooks.countByApp(tenantId, appId), page, limit);
    }

    /** #33 轮换：明文仅此一次返回；轮换即时生效（旧 secret 立即失效）。 */
    public Map<String, Object> rotate(UUID appId, UUID hookId) {
        FlowWebhook hook = loadOr404(appId, hookId);
        String secret = randomSecret();
        if (!hooks.updateSecret(TenantContext.tenantId(), appId, hook.id(),
                TokenGenerator.sha256Hex(secret))) {
            throw BusinessException.notFound();
        }
        log.info("flow_hook_rotated hookId={} flowId={} rotatedBy={}", hook.id(), hook.flowId(),
                TenantContext.subjectOrNull());
        return Map.of("id", hook.id().toString(), "secret", secret);
    }

    /** #33 删除：软删，重复删除 404（守卫式，无二次副作用）。 */
    public UUID delete(UUID appId, UUID hookId) {
        loadOr404(appId, hookId);
        if (!hooks.softDelete(TenantContext.tenantId(), appId, hookId)) {
            throw BusinessException.notFound();
        }
        log.info("flow_hook_deleted hookId={} deletedBy={}", hookId, TenantContext.subjectOrNull());
        return hookId;
    }

    /** #34 入站验签：hookId→hook；X-Hook-Secret 时序安全比较（sha256(presented) vs 库内 hash）。
     *  分层语义（§7.2）：secret 不符 = 401；hook 不存在/未启用 = 404（不泄漏存在性差异）。
     *  方法名含 verifySignature 语义——验签是本方法的唯一职责声明，机械门禁（E25）以
     *  controller 文件内可见的真验签调用为准，本注释非豁免依据。 */
    public FlowWebhook verifySignatureAndResolve(UUID appId, UUID hookId, String presentedSecret) {
        FlowWebhook hook = hooks.findByIdForIngress(appId, hookId)
                .filter(FlowWebhook::enabled)
                .orElseThrow(BusinessException::notFound);
        if (!IngressSignatureVerifier.constantEquals(presentedSecret, hook.secretHash())) {
            throw new BusinessException(dev.dimlu.core.common.api.ErrorCode.UNAUTHENTICATED,
                    "webhook secret invalid", Map.of());
        }
        return hook;
    }

    private FlowWebhook loadOr404(UUID appId, UUID hookId) {
        return hooks.findById(TenantContext.tenantId(), appId, hookId)
                .orElseThrow(BusinessException::notFound);
    }

    private static String randomSecret() {
        byte[] raw = new byte[SECRET_BYTES];
        RANDOM.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private static BusinessException invalid(String message) {
        return BusinessException.badRequest(List.of(Map.of(
                "path", "/name", "code", "invalid", "message", message)));
    }

    /** 常量时间比较（sha256(presented) 与库内 hash 比对，§8.2 时序安全）。 */
    private static final class IngressSignatureVerifier {
        static boolean constantEquals(String presentedSecret, String storedHash) {
            if (presentedSecret == null || presentedSecret.isBlank()) return false;
            return dev.dimlu.core.common.json.CanonicalJson.constantEquals(
                    TokenGenerator.sha256Hex(presentedSecret), storedHash);
        }
    }
}
