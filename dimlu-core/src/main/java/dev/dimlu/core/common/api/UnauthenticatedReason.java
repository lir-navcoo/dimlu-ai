package dev.dimlu.core.common.api;

/**
 * 401 reason 五值枚举（P2-SPEC-JWT §4.1，契约字段不可单方改）：
 * missing_token / invalid_token / expired_token / revoked_session / bad_credentials。
 */
public enum UnauthenticatedReason {

    MISSING_TOKEN("missing_token"),
    INVALID_TOKEN("invalid_token"),
    EXPIRED_TOKEN("expired_token"),
    REVOKED_SESSION("revoked_session"),
    BAD_CREDENTIALS("bad_credentials");

    private final String wireValue;

    UnauthenticatedReason(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }
}
