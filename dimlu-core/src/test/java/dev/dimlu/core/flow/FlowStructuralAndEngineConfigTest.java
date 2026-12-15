package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.common.json.StructuralValidator.Issue;
import dev.dimlu.core.flow.config.FlowEngineConfig;
import dev.dimlu.core.flow.infra.FlowDeclarationSchemaValidator;

/**
 * structural 层契约（§3.1 唯一签发文件加载 + §15 H 代码常量）：
 * flow-model.v0.1.json 形状校验（语义仍 TS 权威，Java 不复刻）；
 * 引擎配置项白名单落值（线程池 4/重试 3/audit/30 天清理/schema update）。
 */
class FlowStructuralAndEngineConfigTest {

    @Test
    void schemaValidatorLoadsUniqueIssuedFileAndValidatesShape() {
        var validator = new FlowDeclarationSchemaValidator();
        ObjectMapper mapper = new ObjectMapper();
        try {
            var payload = mapper.readTree("""
                    {"schemaVersion":"0.1.0","flows":[
                      {"id":"f1","title":"F","trigger":{"type":"webhook"},"steps":[]}]}""");
            List<Issue> issues = validator.validateDeclaration(payload);
            assertThat(issues).isEmpty();

            var badType = mapper.readTree("""
                    {"schemaVersion":"0.1.0","flows":[
                      {"id":"f1","title":"F","trigger":{"type":"carrier-pigeon"},"steps":[]}]}""");
            assertThat(validator.validateDeclaration(badType)).isNotEmpty();

            var missingTrigger = mapper.readTree("""
                    {"schemaVersion":"0.1.0","flows":[{"id":"f1","title":"F","steps":[]}]}""");
            assertThat(validator.validateDeclaration(missingTrigger)).isNotEmpty();

            assertThat(validator.validateDeclaration(mapper.readTree("[1,2]"))).isNotEmpty();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void engineConfigurerAppliesContractSignedWhitelistOnly() {
        var cfg = new org.flowable.spring.SpringProcessEngineConfiguration();
        new FlowEngineConfig().flowEngineConfigurer().configure(cfg);
        assertThat(cfg.isEnableHistoryCleaning()).isTrue(); // §15 G：内建 history cleanup
        assertThat(cfg.getCleanInstancesEndedAfterNumberOfDays()).isEqualTo(30); // 30 天保留
        assertThat(cfg.getHistoryLevel()).isEqualTo(org.flowable.common.engine.impl.history.HistoryLevel.AUDIT);
        assertThat(cfg.getAsyncExecutorCorePoolSize()).isEqualTo(4); // 线程池 4
        assertThat(cfg.getAsyncExecutorMaxPoolSize()).isEqualTo(4);
        assertThat(cfg.getAsyncExecutorNumberOfRetries()).isEqualTo(3); // 重试 3
        assertThat(cfg.isAsyncExecutorActivate()).isTrue(); // ACT_RU_JOB 轮询（MQ 不引入）
        assertThat(cfg.getDatabaseSchemaUpdate()).isEqualTo("true"); // 引擎自建自管
    }

    @Test
    void forEachLimitIsContractSignedAt100() {
        assertThat(dev.dimlu.core.flow.config.FlowEngineConstants.FOR_EACH_MAX_ITEMS).isEqualTo(100);
    }
}
