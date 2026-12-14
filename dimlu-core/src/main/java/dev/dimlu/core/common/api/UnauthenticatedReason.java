package dev.dimlu.core.common.api;

/**
 * 401 reason 枚举（P2-SPEC-JWT §4.1 五值 + P4-SPEC §4.3 经签发扩展 +3）：
 * missing_token / invalid_token / expired_token / revoked_session / bad_credentials
 * / invalid_api_key / revoked_api_key / api_key_not_allowed。
 */
public enum UnauthenticatedReason {

    MISSING_TOKEN("missing_token"),
    INVALID_TOKEN("invalid_token"),
    EXPIRED_TOKEN("expired_token"),
    REVOKED_SESSION("revoked_session"),
    BAD_CREDENTIALS("bad_credentials"),
    // P4-SPEC §4.3：X-Api-Key 三态分派扩展（hash 无匹配 / 已吊销 / env 模式开放面关闭）。
    INVALID_API_KEY("invalid_api_key"),
    REVOKED_API_KEY("revoked_api_key"),
    API_KEY_NOT_ALLOWED("api_key_not_allowed");

    private final String wireValue;

    UnauthenticatedReason(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }
}
