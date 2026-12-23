package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import dev.dimlu.core.infra.config.TenantLineConfig;

/**
 * P2-4/P2-5 回归：flow_webhooks 的隔离注释必须与实现一致，防止后续维护者"补上"租户拦截器
 * 导致 #34 入站全挂（P0 回归）。入站真实防线 = app_id 全局唯一 + hookId 随机 UUID +
 * secret 常量时间验签 + hook 不存在/未启用统一 404；controller 不前置查 app。
 */
class FlowWebhookIsolationDocTest {

    private static String read(String relativePath) throws Exception {
        return Files.readString(Path.of(relativePath));
    }

    @Test
    void flowWebhooksIsNotInTenantLineTables() {
        assertThat(new TenantLineConfig().tenantTables()).doesNotContain("flow_webhooks");
    }

    @Test
    void mapperAndSchemaCommentsMatchRealIngressDefense() throws Exception {
        String mapper = read("src/main/resources/mapper/FlowWebhookMapper.xml");
        String schema = read("db/schema.sql");

        // 禁止与实现方向相反的旧注释（P2-4 / P2-5）
        assertThat(mapper).doesNotContain("已纳入 TENANT_TABLES");
        assertThat(schema).doesNotContain("flow_webhooks 纳入 TenantLineConfig.TENANT_TABLES");
        assertThat(mapper).doesNotContain("controller 先查 app");

        // 真实防线必须写明（P2-4 / P2-5）
        assertThat(mapper).contains("不进 TENANT_TABLES").contains("app_id 全局唯一")
                .contains("常量时间验签").contains("统一 404");
        assertThat(schema).contains("不进 TenantLineConfig.TENANT_TABLES")
                .contains("租户上下文建立之前");
    }
}
