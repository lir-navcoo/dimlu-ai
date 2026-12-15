package dev.dimlu.core.common.api;
// SECURITY-WAIVER E29: 登录路径 rate-limiter 类门禁由账号锁定替代（AC-JWT-04：连续 5 次失败锁 15min，users.failed_attempts）；IP 限流显式不做（P2-SPEC-JWT §13）。命中词为错误信封的 code 字段，非敏感路由。

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import dev.dimlu.core.common.audit.WriteAuditRecorder;

/** 全局异常归一化（E06：禁止空 catch；错误响应不泄漏堆栈）。 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final WriteAuditRecorder writeAuditRecorder;

    /** Spring 装配构造：接入被拒写审计补记（P4-SPEC §3.3 / AC-OA-11，含 4xx/5xx）。 */
    @Autowired
    public GlobalExceptionHandler(WriteAuditRecorder writeAuditRecorder) {
        this.writeAuditRecorder = writeAuditRecorder;
    }

    /** 测试兼容构造：不接审计（用户态与既有测试行为不变）。 */
    public GlobalExceptionHandler() {
        this(null);
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Object>> handleBusiness(BusinessException ex) {
        // 被拒写补记（key 态 + 写方法才落；业务事务已回滚，审计独立落库，AC-OA-11）
        if (writeAuditRecorder != null) {
            writeAuditRecorder.recordRejected(ex.httpStatus());
        }
        Object data = ex.data() == null ? Map.of() : ex.data();
        // §4.3 契约：校验类错误对外统一为 data.issues；内部仍用 List<Issue> 承载，
        // 归一化只在这个公共边界做一次，避免每个抛错点各写一种形状。
        if (data instanceof List<?> issues) {
            data = Map.of("issues", issues);
        }
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(ex.httpStatus());
        // E38/P4-SPEC-ORCHESTRATION §7.2：429 必带 Retry-After（秒，到 resetAt 窗口边界）。
        // data.resetAt 由限流抛出点（flow-manual/flow-webhook）随信封携带；C7 key 态 429
        // 由 ApiKeyOpenApiGate 直接写出（同语义），此处覆盖异常路径。
        if (ex.error() == ErrorCode.RATE_LIMITED && data instanceof Map<?, ?> rateData
                && rateData.get("resetAt") != null) {
            try {
                java.time.Instant resetAt = java.time.Instant.parse(rateData.get("resetAt").toString());
                builder.header("Retry-After", String.valueOf(Math.max(1,
                        java.time.Duration.between(java.time.Instant.now(), resetAt).getSeconds())));
            } catch (RuntimeException badResetAt) {
                // resetAt 形状异常时缺头优于错误头（不伪造窗口边界）
            }
        }
        return builder
                .body(ApiResponse.fail(ex.error(), ex.getMessage(), data));
    }

    /** 401 统一出口（P2-SPEC-JWT §4.1）：message 按来源（登录失败恒为「账号或密码错误」），带 WWW-Authenticate。 */
    @ExceptionHandler(UnauthenticatedException.class)
    public ResponseEntity<ApiResponse<Object>> handleUnauthenticated(UnauthenticatedException ex) {
        // 日志只记 reason 与 requestId，不含凭证材料（E16 / AC-JWT-19）
        log.warn("unauthenticated requestId={} reason={}",
                dev.dimlu.core.common.context.TenantContext.requestId(), ex.reason().wireValue());
        return ResponseEntity.status(ErrorCode.UNAUTHENTICATED.httpStatus())
                .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .body(ApiResponse.fail(ErrorCode.UNAUTHENTICATED, ex.getMessage(), ex.data()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class,
            MissingRequestHeaderException.class})
    public ResponseEntity<ApiResponse<Object>> handleBadRequest(Exception ex) {
        // 只记异常类型，不记请求体（E16）
        log.warn("bad request: {}", ex.getClass().getSimpleName());
        if (writeAuditRecorder != null) {
            writeAuditRecorder.recordRejected(400);
        }
        Map<String, Object> data = Map.of("issues",
                List.of(Map.of("path", "", "code", "invalid_request", "message", "malformed request body")));
        return ResponseEntity.badRequest()
                .body(ApiResponse.fail(ErrorCode.VALIDATION_FAILED, "invalid request", data));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Object>> handleUnexpected(Exception ex) {
        // 日志带 requestId，响应不泄漏堆栈（§4.3）
        log.error("unexpected error requestId={}", dev.dimlu.core.common.context.TenantContext.requestId(), ex);
        if (writeAuditRecorder != null) {
            writeAuditRecorder.recordRejected(500);
        }
        return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.httpStatus())
                .body(ApiResponse.fail(ErrorCode.INTERNAL_ERROR, "internal server error", Map.of()));
    }
}
