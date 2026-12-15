package dev.dimlu.core.flow.port;

import java.util.UUID;

/**
 * 数据行变更触发端口（P4-SPEC-ORCHESTRATION §4.1 data.changed）：实现 = FlowTriggerService。
 * 在 DataRowService 写事务内调用（引擎共享事务管理器 → 同事务原子启动，AC-OR-07/E04：
 * 业务写回滚则实例启动同回滚）。data 层只依赖本端口，不依赖 flow 实现类。
 */
public interface RowChangeTrigger {

    void onRowChanged(UUID appId, String modelId, UUID rowId, String op, long version);
}
