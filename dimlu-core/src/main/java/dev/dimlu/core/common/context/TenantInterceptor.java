package dev.dimlu.core.common.context;

import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import dev.dimlu.core.common.config.DimluProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 每个请求把 env 注入的 tenant/user 写入 ThreadLocal，并生成/透传 requestId。
 * 请求头中的 X-Tenant-Id / X-User-Id 一律忽略（§1.3 禁止请求传入）。
 */
@Component
public class TenantInterceptor implements HandlerInterceptor {

    private static final String REQUEST_ID_HEADER = "X-Request-Id";
    private final DimluProperties props;

    public TenantInterceptor(DimluProperties props) {
        this.props = props;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String incoming = request.getHeader(REQUEST_ID_HEADER);
        String requestId = (incoming == null || incoming.isBlank()) ? UUID.randomUUID().toString() : incoming;
        TenantContext.set(props.getTenantId(), props.getUserId(), requestId);
        MDC.put("requestId", requestId);
        response.setHeader(REQUEST_ID_HEADER, requestId);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        TenantContext.clear();
        MDC.remove("requestId");
    }
}
