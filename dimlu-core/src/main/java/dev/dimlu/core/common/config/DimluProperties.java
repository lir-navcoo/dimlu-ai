package dev.dimlu.core.common.config;

import java.util.UUID;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.NotBlank;

/**
 * 绑定 dimlu.* 配置项；缺失在启动时由占位符解析或 AuthModeGuard fail-fast（P2-SPEC-JWT §7.3）。
 * tenant-id/user-id 的必填性改为按 auth.mode 由 AuthModeGuard 校验（env 必填 / jwt 禁止设置）。
 */
@Validated
@ConfigurationProperties(prefix = "dimlu")
public class DimluProperties {

    private UUID tenantId;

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
    private Auth auth = new Auth();
    private Data data = new Data();
    private Credentials credentials = new Credentials();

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
    public Auth getAuth() { return auth; }
    public void setAuth(Auth auth) { this.auth = auth; }
    public Data getData() { return data; }
    public void setData(Data data) { this.data = data; }
    public Credentials getCredentials() { return credentials; }
    public void setCredentials(Credentials credentials) { this.credentials = credentials; }

    public static class Compile {
        private String mode = "structural";
        /**
         * node 编译服务 base URL（P3-SPEC §8：DIMLU_P3_COMPILER_URL，mode=node 时必填）；
         * 默认空串、不生成默认值——mode=structural 时不校验，mode=node 时 CompileModeGuard fail-fast。
         */
        private String compilerUrl = "";
        /** Java→node 连接超时（§7.1 预算：1s）；契约固定，非 env 可调（AC-12）。 */
        private int connectTimeoutMs = 1000;
        /** Java→node 读取超时（§7.1 预算：3s，P1 AC-23 已锁 compile ≤3s）；契约固定，非 env 可调（AC-12）。 */
        private int readTimeoutMs = 3000;

        public String getMode() { return mode; }
        public void setMode(String mode) { this.mode = mode; }
        public String getCompilerUrl() { return compilerUrl; }
        public void setCompilerUrl(String compilerUrl) { this.compilerUrl = compilerUrl; }
        public int getConnectTimeoutMs() { return connectTimeoutMs; }
        public void setConnectTimeoutMs(int connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }
        public int getReadTimeoutMs() { return readTimeoutMs; }
        public void setReadTimeoutMs(int readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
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

    /** 认证模式（P2-SPEC-JWT §7.3）：mode 默认 env；jwt-secret 仅 jwt 模式必填，治理对齐 ADR-0005 决策 3。 */
    public static class Auth {
        /** 取值 env|jwt；非法值由 AuthModeGuard 启动失败指名。 */
        private String mode = "env";
        /** DIMLU_P2_JWT_SECRET：jwt 模式必填且 ≥32 字节 CSPRNG；env 模式忽略（可为空）。 */
        private String jwtSecret;

        public String getMode() { return mode; }
        public void setMode(String mode) { this.mode = mode; }
        public String getJwtSecret() { return jwtSecret; }
        public void setJwtSecret(String jwtSecret) { this.jwtSecret = jwtSecret; }
    }

    /** C2 数据面双模式（P4-SPEC-DATA §5.3）：demo 默认零行为；platform 显式开启服务端查询。 */
    public static class Data {
        /** demo|platform；非法值由 DataModeGuard 启动失败指名字段（E18）。 */
        private String mode = "demo";
        /** HTTP host allowlist（逗号分隔，默认空=全拒，SSRF 防护，§2.4）。 */
        private String httpAllowlist = "";

        public String getMode() { return mode; }
        public void setMode(String mode) { this.mode = mode; }
        public String getHttpAllowlist() { return httpAllowlist; }
        public void setHttpAllowlist(String httpAllowlist) { this.httpAllowlist = httpAllowlist; }
    }

    /** C5 凭据主密钥（P4-SPEC-INTEGRATION §15.1）：启动 fail-fast 校验在 CredentialVault（E18）。 */
    public static class Credentials {
        /** DIMLU_C2_CREDENTIALS_MASTER_KEY：32 字节 base44/hex；缺失/非法启动失败指名（CredentialVault）。 */
        private String masterKey = "";
        /** DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS：轮换窗口旧钥（可选，缺省无，§15.6）。 */
        private String masterKeyPrevious = "";

        public String getMasterKey() { return masterKey; }
        public void setMasterKey(String masterKey) { this.masterKey = masterKey; }
        public String getMasterKeyPrevious() { return masterKeyPrevious; }
        public void setMasterKeyPrevious(String masterKeyPrevious) { this.masterKeyPrevious = masterKeyPrevious; }
    }
}
