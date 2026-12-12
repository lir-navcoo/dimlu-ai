package dev.dimlu.core.common.config;

import java.util.UUID;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** 绑定 dimlu.* 配置项；缺失在启动时由 Spring 占位符解析直接失败（fail-fast）。 */
@Validated
@ConfigurationProperties(prefix = "dimlu")
public class DimluProperties {

    @NotNull
    private UUID tenantId;

    @NotNull
    private UUID userId;

    /** 当前签发 kid（P0-A / §6.4.3）；格式与熵由 SigningKeyRing 启动时校验。 */
    private String signingActiveKid;

    /** active kid 对应的 HMAC 密钥（沿用原名，语义收窄为当前主密钥）。 */
    @NotBlank
    private String signingSecret;

    /** 仅用于验签的 accepted 映射，JSON 对象字符串，默认 {}。 */
    private String signingAcceptedKeys = "{}";

    /** 启动覆盖检查开关；生产恒开，测试 profile 关闭。 */
    private boolean signingCoverageCheckOnStartup = true;

    private Compile compile = new Compile();
    private Storage storage = new Storage();

    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getUserId() { return userId; }
    public void setUserId(UUID userId) { this.userId = userId; }
    public String getSigningActiveKid() { return signingActiveKid; }
    public void setSigningActiveKid(String signingActiveKid) { this.signingActiveKid = signingActiveKid; }
    public String getSigningSecret() { return signingSecret; }
    public void setSigningSecret(String signingSecret) { this.signingSecret = signingSecret; }
    public String getSigningAcceptedKeys() { return signingAcceptedKeys; }
    public void setSigningAcceptedKeys(String signingAcceptedKeys) { this.signingAcceptedKeys = signingAcceptedKeys; }
    public boolean isSigningCoverageCheckOnStartup() { return signingCoverageCheckOnStartup; }
    public void setSigningCoverageCheckOnStartup(boolean signingCoverageCheckOnStartup) {
        this.signingCoverageCheckOnStartup = signingCoverageCheckOnStartup;
    }
    public Compile getCompile() { return compile; }
    public void setCompile(Compile compile) { this.compile = compile; }
    public Storage getStorage() { return storage; }
    public void setStorage(Storage storage) { this.storage = storage; }

    public static class Compile {
        private String mode = "structural";
        public String getMode() { return mode; }
        public void setMode(String mode) { this.mode = mode; }
    }

    public static class Storage {
        @NotBlank private String endpoint;
        @NotBlank private String accessKey;
        @NotBlank private String secretKey;
        @NotBlank private String bucket;
        private String region = "us-east-1";
        private boolean pathStyle = true;
        private boolean probeOnStartup = true;
        private int connectTimeoutMs = 2000;
        private int readTimeoutMs = 3000;
        private int maxRetries = 2;

        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
        public String getAccessKey() { return accessKey; }
        public void setAccessKey(String accessKey) { this.accessKey = accessKey; }
        public String getSecretKey() { return secretKey; }
        public void setSecretKey(String secretKey) { this.secretKey = secretKey; }
        public String getBucket() { return bucket; }
        public void setBucket(String bucket) { this.bucket = bucket; }
        public String getRegion() { return region; }
        public void setRegion(String region) { this.region = region; }
        public boolean isPathStyle() { return pathStyle; }
        public void setPathStyle(boolean pathStyle) { this.pathStyle = pathStyle; }
        public boolean isProbeOnStartup() { return probeOnStartup; }
        public void setProbeOnStartup(boolean probeOnStartup) { this.probeOnStartup = probeOnStartup; }
        public int getConnectTimeoutMs() { return connectTimeoutMs; }
        public void setConnectTimeoutMs(int connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }
        public int getReadTimeoutMs() { return readTimeoutMs; }
        public void setReadTimeoutMs(int readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
        public int getMaxRetries() { return maxRetries; }
        public void setMaxRetries(int maxRetries) { this.maxRetries = maxRetries; }
    }
}
