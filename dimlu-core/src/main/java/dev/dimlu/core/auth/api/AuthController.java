package dev.dimlu.core.auth.api;
// refresh 原文只在内存流转，不入日志（E16）。

import java.time.Duration;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.dimlu.core.auth.application.AuthService;
import dev.dimlu.core.auth.application.JwtCodec;
import dev.dimlu.core.common.api.ApiResponse;

/**
 * 认证端点（P2-SPEC-JWT §4.2 #16-18）。契约字段固定，不单方改。
 * 两模式均免认证（登录前无凭证，§4.3）；Bearer 由拦截器在其余 /api/** 强制。
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public static final String REFRESH_COOKIE = "dimlu_refresh";
    public static final String COOKIE_PATH = "/api/v1/auth";

    private final AuthService service;

    public AuthController(AuthService service) {
        this.service = service;
    }

    public record LoginRequest(String username, String password) {}

    /** #16：200 {accessToken, tokenType, expiresIn:900, user} + Set-Cookie（HttpOnly/Secure/Strict/Path/Max-Age）。 */
    // SECURITY-WAIVER E29: 登录路径 rate-limiter 由账号锁定替代（AC-JWT-04：连续 5 次失败锁 15min，users.failed_attempts）；
    // IP 限流显式不做（P2-SPEC-JWT §13，解除条件：公网暴露或开放注册回签）。端点级精确登记，非整文件豁免。
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<Object>> login(@RequestBody LoginRequest req) {
        AuthService.LoginResult r = service.login(req.username(), req.password());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, issuedCookie(r.refreshRaw()).toString())
                .body(ApiResponse.ok(Map.of(
                        "accessToken", r.accessToken(),
                        "tokenType", "Bearer",
                        "expiresIn", JwtCodec.ACCESS_TTL_SECONDS,
                        // P4-SPEC-RBAC §6.2 加法扩展：user.role（租户级，与 claim 同值；
                        // 不含 membership 明细，AC-RBAC-29）
                        "user", Map.of("id", r.userId().toString(), "username", r.username(),
                                "tenantId", r.tenantId().toString(), "role", r.role()))));
    }

    /** #17：200 {accessToken, tokenType, expiresIn:900} + 轮换 Set-Cookie（旧 token 即刻吊销）。 */
    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<Object>> refresh(
            @CookieValue(value = REFRESH_COOKIE, required = false) String refreshCookie) {
        AuthService.RefreshResult r = service.refresh(refreshCookie);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, issuedCookie(r.refreshRaw()).toString())
                .body(ApiResponse.ok(Map.of(
                        "accessToken", r.accessToken(),
                        "tokenType", "Bearer",
                        "expiresIn", JwtCodec.ACCESS_TTL_SECONDS,
                        // P4-SPEC-RBAC §6.2 加法扩展：以 users 行当前 role 重签并回传（AC-RBAC-09）
                        "role", r.role())));
    }

    /** #18：200 幂等 + 过期化 Set-Cookie（Max-Age=0）；无 cookie 也返回 200。 */
    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Object>> logout(
            @CookieValue(value = REFRESH_COOKIE, required = false) String refreshCookie) {
        service.logout(refreshCookie);
        ResponseCookie expired = ResponseCookie.from(REFRESH_COOKIE, "")
                .httpOnly(true).secure(true).sameSite("Strict").path(COOKIE_PATH)
                .maxAge(Duration.ZERO).build();
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, expired.toString())
                .body(ApiResponse.ok(Map.of()));
    }

    private static ResponseCookie issuedCookie(String refreshRaw) {
        return ResponseCookie.from(REFRESH_COOKIE, refreshRaw)
                .httpOnly(true).secure(true).sameSite("Strict").path(COOKIE_PATH)
                .maxAge(Duration.ofDays(7)).build();
    }
}
