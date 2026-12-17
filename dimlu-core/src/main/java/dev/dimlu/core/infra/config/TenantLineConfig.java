package dev.dimlu.core.infra.config;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。

import java.util.Collections;
import java.util.List;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import dev.dimlu.core.common.context.TenantContext;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.StringValue;

/**
 * 多租户隔离（E09 / AC-16）：MyBatis-Plus 拦截器对所有 SQL 统一注入 tenant_id。
 * 业务代码禁止手写 tenant_id；无 context 时 getTenantId() 抛异常，从源头拒绝裸查询。
 */
@Configuration
public class TenantLineConfig {

    private static final List<String> TENANT_TABLES = List.of(
            "app", "draft", "revision", "release", "deployment_pointer", "idempotency_key",
            // P4-SPEC-DATA §2.3/§2.4：数据面两表纳入租户隔离（E09/E11），app_id 为第二隔离维度
            "data_rows", "data_connections",
            // P4-SPEC-RBAC §3.2/AC-RBAC-25：应用级 membership 纳入租户隔离（第一列 tenant_id、
            // 复合唯一/复合外键以 tenant_id 打头，uq_membership_user_app/fk_membership_app）。
            // app_membership_audit 不进本列表（对齐 C7 审计表豁免先例）：tenant_id 写入方显式携带。
            "app_membership");
    // P4-SPEC-ORCHESTRATION §8.2 已知坑（api_keys 同源先例）：flow_webhooks 的 #34 入站
    // 发生在租户上下文建立之前，纳入拦截器即入站全挂——不进 TENANT_TABLES，
    // 查询/插入显式携带 tenant_id（E09）。flow_deployments 同规则（台账与 hook 同族平台表）。
    // ACT_* 引擎表不在射程（引擎自管 schema，E17 显式偏差）——隔离由 FlowRunAccessService
    // 单点强制注入 tenantId（AC-OR-12，P0 评审项）。

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        TenantLineHandler handler = new TenantLineHandler() {
            @Override
            public Expression getTenantId() {
                return new StringValue(TenantContext.tenantId().toString());
            }

            @Override
            public String getTenantIdColumn() {
                return "tenant_id";
            }

            @Override
            public boolean ignoreTable(String tableName) {
                // 业务表（含 C2 数据面两表）全部参与隔离；其余（如系统表）忽略
                return !TENANT_TABLES.contains(tableName.toLowerCase());
            }
        };
        interceptor.addInnerInterceptor(new TenantLineInnerInterceptor(handler));
        return interceptor;
    }

    /** 保留给需要显式列名的扩展点（当前 P1 仅使用默认 tenant_id）。 */
    public List<String> tenantTables() {
        return Collections.unmodifiableList(TENANT_TABLES);
    }
}
