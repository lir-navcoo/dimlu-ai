package dev.dimlu.core.infra.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import dev.dimlu.core.apikey.api.ApiKeyOpenApiGate;
import dev.dimlu.core.common.context.TenantInterceptor;

/**
 * 装配：注册租户/请求上下文拦截器（所有 /api 与 /internal 请求）+ 开放面门
 * （仅 key 态生效：限流计数 + 非开放端点 404 隐藏，P4-SPEC §2.4/§6）。
 * 顺序约束：先三态分派建上下文，后开放面门（门依赖 TenantContext 的 key 态判定）。
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final TenantInterceptor tenantInterceptor;
    private final ApiKeyOpenApiGate apiKeyOpenApiGate;

    public WebConfig(TenantInterceptor tenantInterceptor, ApiKeyOpenApiGate apiKeyOpenApiGate) {
        this.tenantInterceptor = tenantInterceptor;
        this.apiKeyOpenApiGate = apiKeyOpenApiGate;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(tenantInterceptor).addPathPatterns("/api/**", "/internal/**").order(0);
        registry.addInterceptor(apiKeyOpenApiGate).addPathPatterns("/api/**", "/internal/**").order(1);
    }
}
