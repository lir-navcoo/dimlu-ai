package dev.dimlu.core.data.application;

import java.io.BufferedWriter;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.app.port.AppRepository;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.data.domain.DataRow;
import dev.dimlu.core.data.port.DataRowRepository;
import dev.dimlu.core.data.port.DataRowRepository.Filter;

/**
 * 服务端 CSV 导出（P4-SPEC-CONSOLE §4.3 端点 #43，主理人裁定值 B）：
 * 同步流式——预检 count 通过后 fetchSize 流读 + OutputStream 直写，不缓存全量（无临时文件）。
 * 上限 50,000 行独立契约值（#27 的 1000 行不适用导出）：预检超限 422 EXPORT_LIMIT_EXCEEDED
 * {limit,total}，在任何字节写出之前拒绝（AC-CN-17 不流半截）。
 * 超时预算 8s（Controller 层传入）：中途超时 = 客户端拿到不完整文件，X-Dimlu-Export-Total
 * 供下载方核对行数一致性（§4.3 流式固有边界，不伪装成功）。
 * 审计：用户态日志专用字段（requestId/主体/modelId/rowCount/耗时），不含行内容，
 * 不进 C7 api_write_audit（契约裁决）。
 * GATE-WAIVER E29: 本服务非敏感写端点（GET 读幂等 + 预检 + 8s 预算即主防线；数据 API
 * 不纳入 C7 限流是 C2 §8 锁定裁决，仅用户态）——门禁命中为撇号配对伪命中
 * （char 字面量 ',' 与类名 Encoder 的 "code" 子串被误读），非真实缺口。
 */
@Service
public class DataExportService {

    /** 行数上限（契约锁定值，§4.3；变更须回签 Spec）。 */
    static final long EXPORT_ROW_LIMIT = 50_000;

    private static final Logger log = LoggerFactory.getLogger(DataExportService.class);
    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private final DataRowRepository rows;
    private final DataModelResolver models;
    private final AppRepository apps;
    private final ObjectMapper mapper = new ObjectMapper();

    public DataExportService(DataRowRepository rows, DataModelResolver models, AppRepository apps) {
        this.rows = rows;
        this.models = models;
        this.apps = apps;
    }

    /**
     * 导出计划：app 归属 404、模型未发布/草稿态 422（与写入同源 #22-27 白名单语义逐字复用）、
     * filter/sort 白名单 400、预检超限 422。全部校验在流式写出前完成（显式失败纪律）。
     */
    public ExportPlan plan(UUID appId, String modelId, List<String> filterRaw, String sortRaw) {
        if (apps.findById(appId).isEmpty()) throw BusinessException.notFound();
        JsonNode model = models.model(appId, modelId);
        List<Filter> filters = DataRowQueryParser.parseFilters(model, filterRaw);
        DataRowQueryParser.Sort sort = DataRowQueryParser.parseSort(model, sortRaw);
        long total = rows.count(appId, modelId, filters);
        if (total > EXPORT_ROW_LIMIT) {
            throw BusinessException.exportLimitExceeded(EXPORT_ROW_LIMIT, total);
        }
        List<String> columns = new ArrayList<>();
        for (JsonNode field : model.path("fields")) {
            columns.add(field.path("id").asText());
        }
        columns.add("id");
        columns.add("createdAt");
        columns.add("updatedAt");
        return new ExportPlan(appId, modelId, filters, sort.field(), sort.desc(), sort.numeric(), total, columns);
    }

    /**
     * 流式写出（须在事务/活跃会话内执行——MyBatis Cursor 绑定 SqlSession）：
     * UTF-8 BOM + 表头（声明字段序 + id/createdAt/updatedAt）+ 数据行；返回已写出行数。
     * 超预算即终止流（不写错误体——头已提交），rowCount < plan.total 由下载方经 total 头检出。
     */
    @Transactional(readOnly = true)
    public long writeCsv(ExportPlan plan, OutputStream out, long budgetMs) {
        long deadline = System.nanoTime() + budgetMs * 1_000_000L;
        long started = System.nanoTime();
        long written;
        try {
            out.write(UTF8_BOM);
            Writer writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
            writer.write(headerLine(plan.columns()));
            written = streamRows(plan, writer, deadline);
            writer.flush();
        } catch (ExportBudgetExceeded budget) {
            written = budget.written;
            log.warn("export budget exceeded requestId={} subject={} modelId={} written={} expected={}",
                    TenantContext.requestId(), TenantContext.subjectOrNull(), plan.modelId(), written, plan.total());
        } catch (java.io.IOException io) {
            throw new IllegalStateException("export stream write failed", io);
        }
        audit(plan, written, started);
        return written;
    }

    /** 流读直写：逐行编码，不缓存全量（fetchSize 流读由仓储承担，AC-CN-20）。 */
    private long streamRows(ExportPlan plan, Writer writer, long deadline) throws java.io.IOException {
        long[] written = {0};
        rows.streamAll(plan.appId(), plan.modelId(), plan.filters(), plan.sortField(), plan.sortDesc(), plan.sortNumeric(),
                row -> {
                    if (System.nanoTime() > deadline) {
                        throw new ExportBudgetExceeded(written[0]);
                    }
                    try {
                        writer.write(rowLine(plan.columns(), row));
                    } catch (java.io.IOException e) {
                        throw new IllegalStateException("export row write failed", e);
                    }
                    written[0]++;
                });
        return written[0];
    }

    private String headerLine(List<String> columns) {
        StringBuilder line = new StringBuilder();
        for (String column : columns) {
            if (line.length() > 0) line.append(',');
            line.append(DataCsvEncoder.rfc4180(column));
        }
        return line.append('\r').append('\n').toString();
    }

    /** 列集 = 声明字段序 + id/createdAt/updatedAt（§4.3）；JSON 型字段紧凑 JSON 字符串。 */
    private String rowLine(List<String> columns, DataRow row) throws java.io.IOException {
        JsonNode data = mapper.readTree(row.dataJson());
        StringBuilder line = new StringBuilder();
        for (String column : columns) {
            if (line.length() > 0) line.append(',');
            switch (column) {
                case "id" -> line.append(DataCsvEncoder.rfc4180(row.id().toString()));
                case "createdAt" -> line.append(DataCsvEncoder.rfc4180(
                        row.createdAt() == null ? "" : row.createdAt().toString()));
                case "updatedAt" -> line.append(DataCsvEncoder.rfc4180(
                        row.updatedAt() == null ? "" : row.updatedAt().toString()));
                default -> line.append(DataCsvEncoder.encodeCell(data.path(column), mapper));
            }
        }
        return line.append('\r').append('\n').toString();
    }

    /**
     * 审计日志（AC-CN-21）：requestId/主体/modelId/rowCount/耗时——不含行数据内容，
     * 不进 C7 api_write_audit（key 态表；导出为用户态动作，契约裁决）。
     */
    private void audit(ExportPlan plan, long written, long startedNanos) {
        log.info("data_export requestId={} subject={} tenant={} appId={} modelId={} rowCount={} "
                        + "expected={} durationMs={}",
                TenantContext.requestId(), TenantContext.subjectOrNull(), TenantContext.tenantIdOrNull(),
                plan.appId(), plan.modelId(), written, plan.total(),
                (System.nanoTime() - startedNanos) / 1_000_000);
    }

    /** 预检通过后的导出计划：全部白名单校验产物 + 预检计数（= X-Dimlu-Export-Total 头值）。 */
    public record ExportPlan(UUID appId, String modelId, List<Filter> filters,
                             String sortField, boolean sortDesc, boolean sortNumeric, long total,
                             List<String> columns) {}

    /** 流内预算终止信号（私有哨兵，不外泄为业务错误码——超时语义 = 不完整文件 + total 头核对）。 */
    private static final class ExportBudgetExceeded extends RuntimeException {
        final long written;
        ExportBudgetExceeded(long written) { super(); this.written = written; }
    }
}
