package dev.dimlu.core.connection.application;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;

import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.PageQuery;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.vault.CredentialVault;
import dev.dimlu.core.data.domain.DataConnection;
import dev.dimlu.core.data.port.DataConnectionRepository;

/**
 * 连接管理面应用服务（P4-SPEC-INTEGRATION §5.2，#38–41）：
 * 字段校验逐条落入口（E01：kind 枚举/env 名 pattern/凭据二选一互斥/name 唯一）；
 * 凭据写入面（§15.4）：明文 credential 一次写入即时加密（写后不可读回），轮换 = PATCH 重加密；
 * 软删不复活（细则 5，偏离 #36 先例已登记）；幂等：重名 422 重试不双行、部分更新重放 noop。
 * 审计 = 用户态日志（§5.3，配置面非授权面，不落审计表）。
 */
@Service
public class ConnectionService {

    /** 名称/endpoint 长度上限（E01 入口校验；endpoint 为 URL/libpq 串，512 足够 MVP 规模）。 */
    static final int NAME_MAX = 128;
    static final int ENDPOINT_MAX = 512;
    static final String ENV_PATTERN = "^DIMLU_C2_[A-Z0-9_]+$";

    /** #38 列表行视图（无凭据值；加密模式不回 credentialEnv，credentialSource 标志唯一暴露面）。 */
    public record ConnectionView(String id, String name, String kind, String endpoint,
                                 String credentialEnv, String credentialSource,
                                 String createdAt, String updatedAt) {}

    private final DataConnectionRepository connections;
    private final AppService apps;
    private final CredentialVault vault;

    public ConnectionService(DataConnectionRepository connections, AppService apps, CredentialVault vault) {
        this.connections = connections;
        this.apps = apps;
        this.vault = vault;
    }

    public record CreateRequest(String name, String kind, String endpoint,
                                String credentialEnv, String credential) {}

    /** #39 创建：201；重名/形状/env 名不匹配/凭据二选一冲突 422；app 不存在/跨租户 404。 */
    public ConnectionView create(UUID appId, CreateRequest req) {
        requireApp(appId);
        validateName(req.name());
        validateKind(req.kind());
        validateEndpoint(req.endpoint());
        CredentialFields fields = CredentialFields.of(req.credentialEnv(), req.credential());
        if (connections.findByAppAndName(appId, req.name().trim()).isPresent()) {
            throw conflict("/name", "field.duplicate", "connection name already exists: " + req.name().trim());
        }
        UUID id = UUID.randomUUID();
        String cipher = fields.encrypt(vault, TenantContext.tenantId().toString(), appId.toString(), id.toString());
        DataConnection connection = new DataConnection(id, appId, req.name().trim(), req.kind().trim(),
                req.endpoint().trim(), fields.credentialEnv(), cipher, TenantContext.userId(),
                java.time.Instant.now(), java.time.Instant.now(), null);
        connections.insert(connection);
        return toView(connection);
    }

    public record PatchRequest(String name, String kind, String endpoint,
                               String credentialEnv, String credential) {}

    /** #40 部分更新（同值重放 noop 200）：凭据轮换 = 新 credential 按当前主密钥重加密（§15.4）。 */
    public ConnectionView patch(UUID appId, UUID connectionId, PatchRequest req) {
        requireApp(appId);
        DataConnection current = connections.findByAppAndId(appId, connectionId)
                .orElseThrow(BusinessException::notFound);
        String name = req.name() == null ? current.name() : validatedName(req.name());
        // 改名撞活跃重名 → 422（uq_conn_app_name 对应的入口校验，不静默吞唯一冲突）
        if (!name.equals(current.name())) {
            connections.findByAppAndName(appId, name).ifPresent(existing -> {
                if (!existing.id().equals(connectionId)) {
                    throw conflict("/name", "field.duplicate", "connection name already exists: " + name);
                }
            });
        }
        String kind = req.kind() == null ? current.kind() : validatedKind(req.kind());
        String endpoint = req.endpoint() == null ? current.endpoint() : validatedEndpoint(req.endpoint());
        // 凭据二选一（细则 6）：两者同现 422；都不出现 = 保持现有模式不变（同值重放 noop）；
        // 新 credential = 轮换语义（按当前主密钥重加密覆盖，旧密文不保留，§15.4）
        if (req.credentialEnv() != null && req.credential() != null) {
            throw conflict("/credential", "field.conflict",
                    "credentialEnv and credential are mutually exclusive");
        }
        String env;
        String cipher;
        String newPlaintext = null;
        if (req.credential() != null) {
            if (req.credential().isBlank()) {
                throw conflict("/credential", "field.invalid", "credential must not be blank");
            }
            env = null;
            cipher = null;
            newPlaintext = req.credential().trim();
        } else if (req.credentialEnv() != null) {
            validateEnvName(req.credentialEnv().trim());
            env = req.credentialEnv().trim();
            cipher = null;
        } else {
            env = current.credentialEnv();
            cipher = current.credentialCipher();
        }
        if (env == null && newPlaintext == null && cipher == null) {
            throw conflict("/credential", "field.conflict",
                    "connection requires exactly one of credentialEnv or credential");
        }
        String finalCipher = newPlaintext != null ? fieldsEncrypt(newPlaintext, appId, connectionId) : cipher;
        DataConnection updated = new DataConnection(connectionId, appId, name, kind, endpoint,
                env, finalCipher, current.createdBy(), current.createdAt(), java.time.Instant.now(), null);
        connections.updateRow(updated);
        return toView(updated);
    }

    /** #41 软删：200 {id}；已删/不存在第二次 404（AC-OA-04 先例）；不复活（细则 5）。 */
    public void delete(UUID appId, UUID connectionId) {
        requireApp(appId);
        if (!connections.softDelete(appId, connectionId)) {
            throw BusinessException.notFound();
        }
    }

    /** #38 分页列表：{items,total,page,limit,hasMore}；kind 可选过滤。 */
    public PageResult<ConnectionView> list(UUID appId, String kind, PageQuery pq) {
        requireApp(appId);
        if (kind != null && !kind.isBlank() && !"postgres".equals(kind) && !"http".equals(kind)) {
            throw conflict("/kind", "field.invalid", "kind only allows postgres or http");
        }
        String filter = kind == null || kind.isBlank() ? null : kind;
        List<ConnectionView> items = connections
                .listByApp(appId, filter, (pq.page() - 1) * pq.limit(), pq.limit())
                .stream().map(ConnectionService::toView).toList();
        long total = connections.countByApp(appId, filter);
        return PageResult.of(items, total, pq.page(), pq.limit());
    }

    /** 连接存在性点查（#42 与 delegate 共用；不存在/跨租户统一 404，E09）。 */
    public DataConnection requireActive(UUID appId, UUID connectionId) {
        requireApp(appId);
        return connections.findByAppAndId(appId, connectionId).orElseThrow(BusinessException::notFound);
    }

    private void requireApp(UUID appId) {
        apps.get(appId); // 不存在/跨租户统一 404（P1 #2 先例）
    }

    // ---- 凭据写入面（§15.4）：明文一次写入即时加密；互斥校验在入口（E01） ----

    private String fieldsEncrypt(String plaintext, UUID appId, UUID connectionId) {
        return vault.encrypt(plaintext, TenantContext.tenantId().toString(),
                appId.toString(), connectionId.toString());
    }

    record CredentialFields(String credentialEnv, String plaintext) {

        /** 二选一互斥（细则 6）：两者同现/都不出现 422；env 名 pattern 校验（E01）。 */
        static CredentialFields of(String credentialEnv, String credential) {
            boolean hasEnv = credentialEnv != null && !credentialEnv.isBlank();
            boolean hasPlain = credential != null && !credential.isBlank();
            if (hasEnv && hasPlain) {
                throw conflict("/credential", "field.conflict",
                        "credentialEnv and credential are mutually exclusive");
            }
            if (!hasEnv && !hasPlain) {
                throw conflict("/credential", "field.conflict",
                        "connection requires exactly one of credentialEnv or credential");
            }
            if (hasEnv) {
                validateEnvName(credentialEnv.trim());
                return new CredentialFields(credentialEnv.trim(), null);
            }
            return new CredentialFields(null, credential.trim());
        }

        String encrypt(CredentialVault vault, String tenantId, String appId, String connectionId) {
            return plaintext == null ? null
                    : vault.encrypt(plaintext, tenantId, appId, connectionId);
        }
    }

    private static void validateEnvName(String env) {
        if (env == null || !env.matches(ENV_PATTERN)) {
            throw conflict("/credentialEnv", "field.invalid",
                    "credentialEnv must match ^DIMLU_C2_[A-Z0-9_]+$");
        }
    }

    private static void validateName(String name) {
        validatedName(name);
    }

    private static String validatedName(String name) {
        if (name == null || name.isBlank() || name.trim().length() > NAME_MAX) {
            throw conflict("/name", "field.invalid", "name must be 1-" + NAME_MAX + " characters");
        }
        return name.trim();
    }

    private static void validateKind(String kind) {
        validatedKind(kind);
    }

    private static String validatedKind(String kind) {
        if (kind == null || (!"postgres".equals(kind.trim()) && !"http".equals(kind.trim()))) {
            throw conflict("/kind", "field.invalid", "kind only allows postgres or http");
        }
        return kind.trim();
    }

    private static void validateEndpoint(String endpoint) {
        validatedEndpoint(endpoint);
    }

    private static String validatedEndpoint(String endpoint) {
        if (endpoint == null || endpoint.isBlank() || endpoint.trim().length() > ENDPOINT_MAX) {
            throw conflict("/endpoint", "field.invalid",
                    "endpoint must be 1-" + ENDPOINT_MAX + " characters");
        }
        return endpoint.trim();
    }

    private static BusinessException conflict(String path, String code, String message) {
        return BusinessException.validation(List.of(Map.of("path", path, "code", code, "message", message)));
    }

    static ConnectionView toView(DataConnection c) {
        boolean encrypted = c.credentialCipher() != null && !c.credentialCipher().isBlank();
        return new ConnectionView(c.id() == null ? null : c.id().toString(), c.name(), c.kind(),
                c.endpoint(), encrypted ? null : c.credentialEnv(), encrypted ? "encrypted" : "env",
                c.createdAt() == null ? "" : c.createdAt().toString(),
                c.updatedAt() == null ? "" : c.updatedAt().toString());
    }
}
