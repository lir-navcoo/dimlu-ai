package dev.dimlu.core.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import dev.dimlu.core.auth.application.JwtCodec;
import dev.dimlu.core.common.api.UnauthenticatedException;
import dev.dimlu.core.common.api.UnauthenticatedReason;

/** access JWT 验证矩阵（P2-SPEC-JWT §5.1 验证顺序 / AC-JWT-06/07/08；
 *  P4-SPEC-RBAC §6.1 第六步 role claim 校验 / AC-RBAC-08）。 */
class JwtCodecTest {

    private static final String SECRET_1 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String SECRET_2 = "fedcba9876543321fedcba987654321fedcba9876543321fedcba9876543321a";
    private static final UUID SUB = UUID.randomUUID();
    private static final UUID TID = UUID.randomUUID();

    private JwtCodec codec() {
        return new JwtCodec(AuthApiTest.guardForJwtMode());
    }

    private void assertReason(UnauthenticatedException ex, UnauthenticatedReason expected) {
        assertThat(ex.reason()).isEqualTo(expected);
    }

    @Test
    void issuedTokenRoundTripsThroughVerify() throws Exception {
        JwtCodec c = codec();
        Instant now = Instant.now();
        String token = c.issue(SUB, TID, "admin", now);
        JwtCodec.VerifiedClaims claims = c.verify(token, now.plusSeconds(60));
        assertThat(claims.sub()).isEqualTo(SUB);
        assertThat(claims.tid()).isEqualTo(TID);
        assertThat(claims.role()).isEqualTo("admin"); // P4-SPEC-RBAC §6.1：claim 透传
        // header 无 kid（§8.3）
        SignedJWT parsed = SignedJWT.parse(token);
        assertThat(parsed.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.HS256);
        assertThat(parsed.getHeader().getKeyID()).isNull();
    }

    // ---- AC-JWT-06：伪造签名 -> invalid_token，不降级 ----

    @Test
    void forgedSignatureIsInvalidToken() throws Exception {
        JwtCodec c = codec();
        String token = c.issue(SUB, TID, "admin", Instant.now());
        // 用另一把密钥伪造同形 token（claims 相同、签名不同）
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(SUB.toString()).claim("tid", TID.toString())
                .issuer(JwtCodec.ISSUER).audience(JwtCodec.AUDIENCE)
                .issueTime(new Date()).expirationTime(new Date(System.currentTimeMillis() + 60_000))
                .build();
        SignedJWT forged = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256)
                .type(JOSEObjectType.JWT).build(), claims);
        forged.sign(new MACSigner(SECRET_2.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertReasonThrown(c, forged.serialize(), UnauthenticatedReason.INVALID_TOKEN);
        assertThat(token).isNotEqualTo(forged.serialize());
    }

    @Test
    void tamperedPayloadIsInvalidToken() throws Exception {
        JwtCodec c = codec();
        String token = c.issue(SUB, TID, "admin", Instant.now());
        String[] parts = token.split("\\.");
        byte[] payload = java.util.Base64.getUrlDecoder().decode(parts[1]);
        String tamperedPayload = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(new String(payload, java.nio.charset.StandardCharsets.UTF_8)
                        .replace(TID.toString(), UUID.randomUUID().toString())
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String tampered = parts[0] + "." + tamperedPayload + "." + parts[2];
        assertReasonThrown(c, tampered, UnauthenticatedReason.INVALID_TOKEN);
    }

    // ---- AC-JWT-07：过期 -> expired_token ----

    @Test
    void expiredTokenIsExpiredToken() throws Exception {
        JwtCodec c = codec();
        String token = c.issue(SUB, TID, "admin", Instant.now().minusSeconds(900));
        assertReasonThrown(c, token, UnauthenticatedReason.EXPIRED_TOKEN);
    }

    // ---- AC-JWT-08：缺 claim / 非 UUID 形状 -> invalid_token ----

    @Test
    void missingOrMalformedClaimsAreInvalidToken() throws Exception {
        JwtCodec c = codec();
        Instant now = Instant.now();
        // 缺 tid
        assertReasonThrown(c, sign(withClaims(SUB.toString(), null, now)), UnauthenticatedReason.INVALID_TOKEN);
        // 缺 sub
        assertReasonThrown(c, sign(withClaims(null, TID.toString(), now)), UnauthenticatedReason.INVALID_TOKEN);
        // 非 UUID 形状
        assertReasonThrown(c, sign(withClaims("not-a-uuid", TID.toString(), now)),
                UnauthenticatedReason.INVALID_TOKEN);
        assertReasonThrown(c, sign(withClaims(SUB.toString(), "12345", now)),
                UnauthenticatedReason.INVALID_TOKEN);
        // 错误 iss / aud
        assertReasonThrown(c, sign(customBuilder()
                        .subject(SUB.toString()).claim("tid", TID.toString()).claim("role", "admin")
                        .issuer("other").audience(JwtCodec.AUDIENCE)
                        .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(60))).build()),
                UnauthenticatedReason.INVALID_TOKEN);
        assertReasonThrown(c, sign(customBuilder()
                        .subject(SUB.toString()).claim("tid", TID.toString()).claim("role", "admin")
                        .issuer(JwtCodec.ISSUER).audience("other-api")
                        .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(60))).build()),
                UnauthenticatedReason.INVALID_TOKEN);
        // 非法 token 文本 / 空串
        assertReasonThrown(c, "garbage.token.here", UnauthenticatedReason.INVALID_TOKEN);
    }

    /** P2-2 回归：Nimbus 某些构造/版本下 getAudience() 可为 null，必须判 null 后 401，不得 NPE→500。 */
    @Test
    void nullAudienceClaimIsInvalidTokenNotNpe() throws Exception {
        JWTClaimsSet claims = mock(JWTClaimsSet.class);
        when(claims.getAudience()).thenReturn(null);
        assertThatThrownBy(() -> JwtCodec.requireExpectedAudience(claims))
                .isInstanceOf(UnauthenticatedException.class)
                .satisfies(ex -> assertReason((UnauthenticatedException) ex, UnauthenticatedReason.INVALID_TOKEN));
    }

    /** P2-2 回归：签名有效但缺 aud claim 时 NPE 冒泡 500 —— 必须 fail-closed 401 invalid_token。 */
    @Test
    void missingAudienceClaimIsInvalidTokenNotNpe() throws Exception {
        JwtCodec c = codec();
        Instant now = Instant.now();
        String noAud = sign(customBuilder()
                .subject(SUB.toString()).claim("tid", TID.toString()).claim("role", "admin")
                .issuer(JwtCodec.ISSUER)
                .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(60))).build());
        assertReasonThrown(c, noAud, UnauthenticatedReason.INVALID_TOKEN);
        // 正常 aud 仍通过（对照：非泄漏而是精确缺 claim 校验）
        assertThat(c.verify(c.issue(SUB, TID, "admin", now), now.plusSeconds(60)).sub()).isEqualTo(SUB);
    }

    @Test
    void wrongAlgorithmHeaderIsInvalidToken() throws Exception {
        JwtCodec c = codec();
        Instant now = Instant.now();
        SignedJWT wrongAlg = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS512)
                .type(JOSEObjectType.JWT).build(), withClaims(SUB.toString(), TID.toString(), now));
        wrongAlg.sign(new MACSigner(SECRET_1.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertReasonThrown(c, wrongAlg.serialize(), UnauthenticatedReason.INVALID_TOKEN);
    }

    // ---- helpers ----

    private JWTClaimsSet withClaims(String sub, String tid, Instant now) {
        return withClaims(sub, tid, "admin", now);
    }

    private JWTClaimsSet withClaims(String sub, String tid, String role, Instant now) {
        JWTClaimsSet.Builder builder = customBuilder()
                .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(60)))
                .issuer(JwtCodec.ISSUER).audience(JwtCodec.AUDIENCE);
        if (sub != null) builder.subject(sub);
        if (tid != null) builder.claim("tid", tid);
        builder.claim("role", role);
        return builder.build();
    }

    private JWTClaimsSet.Builder customBuilder() {
        return new JWTClaimsSet.Builder();
    }

    private String sign(JWTClaimsSet claims) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256)
                .type(JOSEObjectType.JWT).build(), claims);
        jwt.sign(new MACSigner(SECRET_1.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        return jwt.serialize();
    }

    private void assertReasonThrown(JwtCodec c, String token, UnauthenticatedReason expected) {
        assertThatThrownBy(() -> c.verify(token, Instant.now()))
                .isInstanceOf(UnauthenticatedException.class)
                .satisfies(ex -> assertReason((UnauthenticatedException) ex, expected));
    }
}
