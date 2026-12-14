package dev.dimlu.core.data.api;

import java.util.Map;
import java.util.UUID;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.data.application.DataQueryService;

/**
 * 统一查询端点 #27（P4-SPEC-DATA §4.3）：{transportId, input} -> {rows,total?,truncated,source}。
 * 服务端执行（§5.1 定案）；数据面仅 jwt 用户态（env 模式 404；key 态由 C7 开放面门 404）。
 */
@RestController
@RequestMapping("/api/v1/apps/{appId}/data")
public class DataQueryController {

    private final DataQueryService service;
    private final AuthModeGuard authModeGuard;

    public DataQueryController(DataQueryService service, AuthModeGuard authModeGuard) {
        this.service = service;
        this.authModeGuard = authModeGuard;
    }

    public record QueryRequest(String transportId, JsonNode input) {}

    @PostMapping("/query")
    public ApiResponse<Object> query(@PathVariable UUID appId, @RequestBody QueryRequest req) {
        if (authModeGuard.mode() == AuthModeGuard.Mode.ENV) throw BusinessException.notFound();
        var result = service.query(appId, req.transportId(), req.input());
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("rows", result.rows());
        if (result.total() != null) data.put("total", result.total());
        data.put("truncated", result.truncated());
        data.put("source", result.source());
        return ApiResponse.ok(data);
    }
}
