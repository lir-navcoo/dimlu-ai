package dev.dimlu.core.apikey.infra;

import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import dev.dimlu.core.common.audit.ApiWriteAuditEntry;
import dev.dimlu.core.common.audit.WriteAuditRecorder;
import dev.dimlu.core.common.context.TenantContext;
import jakarta.servlet.http.HttpServletRequest;

/**
 * 写审计端口实现（P4-SPEC §3.3 契约 C7 / AC-OA-11）：
 * 仅 key 态落 api_write_audit；用户态恒 no-op（存量部署零行为变化，AC-OA-14）。
 * 审计行不含请求体（§3.3）；tenant/api_key/requestId 取自服务端上下文，不取自请求；
 * path 取归一化请求 URI（含资源 id）。成功路径由 @Transactional 服务方法内 insert（同事务，E04）；
 * 被拒写由 GlobalExceptionHandler 经 recordRejected 在业务事务回滚后补记。
 * 表不在租户拦截器集合内（认证前无上下文 + 显式归属写入，E09），tenant_id 由本实现显式携带。
 */
@Component
public class WriteAuditRecorderImpl implements WriteAuditRecorder {

    private final WriteAuditMapper mapper;

    public WriteAuditRecorderImpl(WriteAuditMapper mapper) {
        this.mapper = mapper;
    }

    /** 写方法集合（§6 scope 判定同源）：GET/HEAD 是读，不落审计。 */
    private static boolean isWriteMethod(String method) {
        return "POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method)
                || "PATCH".equalsIgnoreCase(method) || "DELETE".equalsIgnoreCase(method);
    }

    @Override
    public ApiWriteAuditEntry entryOrNull(String resourceType, UUID resourceId, int statusCode) {
        if (!TenantContext.isApiKeyState()) return null;
        UUID keyId = TenantContext.apiKeyIdOrNull();
        if (keyId == null) return null;
        HttpServletRequest request = currentRequest();
        return new ApiWriteAuditEntry(TenantContext.tenantId(), keyId,
                request == null ? "" : request.getMethod(),
                request == null ? "" : request.getRequestURI(),
                resourceType, resourceId, TenantContext.requestId(), statusCode);
    }

    @Override
    public void insert(ApiWriteAuditEntry entry) {
        if (entry == null) return;
        WriteAuditDo d = new WriteAuditDo();
        d.setTenantId(entry.tenantId());
        d.setApiKeyId(entry.apiKeyId());
        d.setMethod(entry.method());
        d.setPath(entry.path());
        d.setResourceType(entry.resourceType());
        d.setResourceId(entry.resourceId());
        d.setRequestId(entry.requestId());
        d.setStatusCode(entry.statusCode());
        d.setCreatedAt(java.time.Instant.now());
        mapper.insert(d);
    }

    /**
     * 被拒写补记：key 态 + 写方法才落（含 4xx/5xx，AC-OA-11）；读操作与用户态恒 no-op。
     * resourceType 从归一化路径推导（/apps/{id}/draft -> draft 等）。
     */
    @Override
    public void recordRejected(int statusCode) {
        if (!TenantContext.isApiKeyState()) return;
        HttpServletRequest request = currentRequest();
        if (request == null || !isWriteMethod(request.getMethod())) return;
        String uri = request.getRequestURI();
        insert(new ApiWriteAuditEntry(TenantContext.tenantId(), TenantContext.apiKeyIdOrNull(),
                request.getMethod(), uri, resourceTypeOf(uri), resourceIdOf(uri),
                TenantContext.requestId(), statusCode));
    }

    private static HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return attrs.getRequest();
        }
        return null;
    }

    /** 开放面写端点的 resource_type（P4-SPEC §3.3：app|draft|revision|release|pointer）。 */
    public static String resourceTypeOf(String uri) {
        if (uri.endsWith("/draft/import") || uri.endsWith("/draft")) return "draft";
        if (uri.endsWith("/revisions")) return "revision";
        if (uri.contains("/releases")) return "release";
        if (uri.endsWith("/pointer")) return "pointer";
        if (uri.contains("/apps")) return "app";
        return "";
    }

    /** 主资源 id（§3.3 注释：import/pointer 记 appId；其余取路径段首个 uuid 形态段）。 */
    public static UUID resourceIdOf(String uri) {
        String[] segments = uri.split("/");
        for (int i = segments.length - 1; i >= 0; i--) {
            String seg = segments[i];
            if (UUID_SHAPE.matcher(seg).matches()) return UUID.fromString(seg);
        }
        return null;
    }

    /** uuid 形态前置校验：路径段解析的正常 miss 分支，不走异常控制流（E06）。 */
    private static final java.util.regex.Pattern UUID_SHAPE = java.util.regex.Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
}
