package dev.dimlu.core.auth.application;

import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.ErrorCode;
import dev.dimlu.core.common.api.UnauthenticatedException;
import dev.dimlu.core.common.api.UnauthenticatedReason;
import dev.dimlu.core.common.config.AuthModeGuard;

/**
 * access JWT 编解码（P2-SPEC-JWT §5.1）：HS256、无 kid 环（§8.3）、TTL 900s。
 * 验证顺序固定：签名 -> exp -> iss -> aud -> sub/tid 形状（UUID）-> role claim 存在且 ∈ 三值
 * （P4-SPEC-RBAC §6.1 第六步：缺 role 的旧 token = 无效 token，不降级）-> 全过才返回 claims；
 * 任一步失败 401 对应 reason，不重试、不降级放行（§5.1）。Bean 由 AuthBeansConfig 装配。
 */
public final class JwtCodec {

    public static final String ISSUER = "dimlu";
    public static final String AUDIENCE = "dimlu-api";
    public static final long ACCESS_TTL_SECONDS = 900;

    /** 租户级角色三值封闭（P4-SPEC-RBAC §6.1 claim 校验唯一来源；wire 值小写）。 */
    public static final java.util.Set<String> ROLE_CLAIM_VALUES =
            java.util.Set.of("admin", "editor", "viewer");

    private final JWSSigner signer;
    private final JWSVerifier verifier;
    private final boolean available;

    /** 验证通过后的 claims 形状：sub/tid/role 仅此来源可信（§7.1，请求中任何租户/角色字段被忽略）。 */
    public record VerifiedClaims(UUID sub, UUID tid, String role) {}

    public JwtCodec(AuthModeGuard guard) {
        // P5-SPEC-ENV-RETIREMENT：env 模式已退役，AuthModeGuard 启动时强制密钥存在且 ≥32B，恒可用。
        String secret = guard.jwtSecret();
        byte[] material = secret.getBytes(StandardCharsets.UTF_8);
        try {
            this.signer = new MACSigner(material);
            this.verifier = new MACVerifier(material);
            this.available = true;
        } catch (JOSEException e) {
            // 密钥强度已由 AuthModeGuard 保证（≥32B）；此分支为防御性 fail-fast
            throw new IllegalStateException("DIMLU_P2_JWT_SECRET 无法构造 HS256 编解码器", e);
        }
    }

    /** 签发 access token：role = users.role 租户级角色（P4-SPEC-RBAC §6.1，claim 只承载租户级）。 */
    public String issue(UUID sub, UUID tid, String role, Instant now) {
        requireAvailable();
        if (role == null || !ROLE_CLAIM_VALUES.contains(role)) {
            throw new IllegalStateException("refusing to issue token without valid tenant role claim");
        }
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(sub.toString())
                .claim("tid", tid.toString())
                .claim("role", role)
                .issuer(ISSUER)
                .audience(AUDIENCE)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(ACCESS_TTL_SECONDS)))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256)
                .type(JOSEObjectType.JWT).build(), claims);
        try {
            jwt.sign(signer);
        } catch (JOSEException e) {
            throw new IllegalStateException("JWT signing failed", e);
        }
        return jwt.serialize();
    }

    public VerifiedClaims verify(String token, Instant now) throws UnauthenticatedException {
        requireAvailable();
        SignedJWT jwt;
        try {
            jwt = SignedJWT.parse(token);
        } catch (ParseException e) {
            throw new UnauthenticatedException(UnauthenticatedReason.INVALID_TOKEN);
        }
        if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())) {
            throw new UnauthenticatedException(UnauthenticatedReason.INVALID_TOKEN);
        }
        try {
            if (!jwt.verify(verifier)) {
                throw new UnauthenticatedException(UnauthenticatedReason.INVALID_TOKEN);
            }
        } catch (JOSEException e) {
            throw new UnauthenticatedException(UnauthenticatedReason.INVALID_TOKEN);
        }
        JWTClaimsSet claims;
        try {
            claims = jwt.getJWTClaimsSet();
        } catch (ParseException e) {
            throw new UnauthenticatedException(UnauthenticatedReason.INVALID_TOKEN);
        }
        Date exp = claims.getExpirationTime();
        if (exp == null || !exp.toInstant().isAfter(now)) {
            throw new UnauthenticatedException(UnauthenticatedReason.EXPIRED_TOKEN);
        }
        if (!ISSUER.equals(claims.getIssuer())) {
            throw new UnauthenticatedException(UnauthenticatedReason.INVALID_TOKEN);
        }
        requireExpectedAudience(claims);
        UUID sub = parseUuidClaim(claims.getSubject());
        UUID tid = parseUuidClaim(claims.getClaim("tid"));
        // 验证顺序第六步（P4-SPEC-RBAC §6.1）：role claim 存在且 ∈ 三值，否则 401 invalid_token；
        // 缺 role 的旧 token = 无效 token，不降级为 viewer（签名有效但语义不全不许进系统）。
        Object rawRole = claims.getClaim("role");
        if (!(rawRole instanceof String role) || !ROLE_CLAIM_VALUES.contains(role)) {
            throw new UnauthenticatedException(UnauthenticatedReason.INVALID_TOKEN);
        }
        return new VerifiedClaims(sub, tid, role);
    }

    /**
     * aud claim 校验（P2-2）：getAudience() 可能为 null（缺 aud 或 Nimbus 兼容分支），
     * 判 null 后统一 fail-closed 401 INVALID_TOKEN，绝不让 NPE 冒泡成 500。
     * 供 null claim 回归测试直击该分支。
     */
    public static void requireExpectedAudience(JWTClaimsSet claims) throws UnauthenticatedException {
        java.util.List<String> aud = claims.getAudience();
        if (aud == null || !aud.contains(AUDIENCE)) {
            throw new UnauthenticatedException(UnauthenticatedReason.INVALID_TOKEN);
        }
    }

    /** 防御性兜底：密钥由 AuthModeGuard 启动时强制（恒可用）；走到这里即装配异常，诚实返回 500 不伪造凭证。 */
    private void requireAvailable() {
        if (!available) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR,
                    "JWT codec not available (startup assembly anomaly)", Map.of());
        }
    }

    private static UUID parseUuidClaim(Object raw) throws UnauthenticatedException {
        if (!(raw instanceof String s)) {
            throw new UnauthenticatedException(UnauthenticatedReason.INVALID_TOKEN);
        }
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            throw new UnauthenticatedException(UnauthenticatedReason.INVALID_TOKEN);
        }
    }
}
