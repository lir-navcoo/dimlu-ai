package dev.dimlu.core.common.config;

import java.util.LinkedHashSet;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * C2 数据面双模式守卫（P4-SPEC-DATA §5.3 / AC-DA-02 / E18）：
 * DIMLU_C2_DATA_MODE 取值 demo（默认）| platform；非法值启动失败指名字段；
 * HTTP host allowlist 默认空=全拒（SSRF 防护，§2.4），只解析 host（不含 scheme/port 的宽松匹配）。
 * demo/platform 只决定前端 transport adapter 是否调服务端 API——数据 API 本身两模式都存在，
 * 不改既有页面行为（零 schema 语义变更）。
 */
@Component
public class DataModeGuard {

    private static final Logger log = LoggerFactory.getLogger(DataModeGuard.class);

    public enum Mode { DEMO, PLATFORM

        ;
        public String wireValue() { return name().toLowerCase(); }
    }

    private final Mode mode;
    /** 正常化后的 host allowlist（小写、去空白；空集合 = 全拒）。 */
    private final Set<String> httpAllowlist;

    public DataModeGuard(DimluProperties props) {
        String raw = props.getData() == null || props.getData().getMode() == null
                ? "demo" : props.getData().getMode().trim();
        switch (raw) {
            case "demo" -> this.mode = Mode.DEMO;
            case "platform" -> this.mode = Mode.PLATFORM;
            default -> throw new IllegalStateException(
                    "dimlu.data.mode 取值非法（只允许 demo 或 platform）: DIMLU_C2_DATA_MODE");
        }
        Set<String> hosts = new LinkedHashSet<>();
        String allow = props.getData() == null ? null : props.getData().getHttpAllowlist();
        if (allow != null && !allow.isBlank()) {
            for (String part : allow.split(",")) {
                String host = part.trim().toLowerCase();
                if (!host.isEmpty()) hosts.add(host);
            }
        }
        this.httpAllowlist = Set.copyOf(hosts);
        log.info("data.mode={} http_allowlist_size={}（P4-SPEC-DATA §5.3/§2.4）",
                mode.wireValue(), httpAllowlist.size());
    }

    public Mode mode() {
        return mode;
    }

    public Set<String> httpAllowlist() {
        return httpAllowlist;
    }

    /** host 精确匹配（大小写不敏感）；空 allowlist 恒 false（默认全拒）。 */
    public boolean allowsHost(String host) {
        return host != null && httpAllowlist.contains(host.toLowerCase());
    }
}
