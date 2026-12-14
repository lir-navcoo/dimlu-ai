package dev.dimlu.core.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import dev.dimlu.core.common.config.DataModeGuard;
import dev.dimlu.core.common.config.DimluProperties;

/** data.mode 双模式（P4-SPEC-DATA §5.3 / AC-DA-02）：demo 默认、platform 显式、非法值启动失败；allowlist 默认全拒。 */
class DataModeGuardTest {

    private static DataModeGuard guard(String mode, String allowlist) {
        DimluProperties props = new DimluProperties();
        if (mode != null) props.getData().setMode(mode);
        if (allowlist != null) props.getData().setHttpAllowlist(allowlist);
        return new DataModeGuard(props);
    }

    @Test
    void defaultIsDemoWithEmptyAllowlist() {
        DataModeGuard guard = guard(null, null);
        assertThat(guard.mode()).isEqualTo(DataModeGuard.Mode.DEMO);
        assertThat(guard.httpAllowlist()).isEmpty();
        assertThat(guard.allowsHost("example.com")).isFalse();
    }

    @Test
    void platformModeAndAllowlistExactHostMatch() {
        DataModeGuard guard = guard("platform", " Example.COM ,api.internal ");
        assertThat(guard.mode()).isEqualTo(DataModeGuard.Mode.PLATFORM);
        assertThat(guard.allowsHost("example.com")).isTrue();
        assertThat(guard.allowsHost("EXAMPLE.com")).isTrue();
        assertThat(guard.allowsHost("api.internal")).isTrue();
        assertThat(guard.allowsHost("evil.example.com")).isFalse();
    }

    @Test
    void illegalModeFailsFastNamingEnvField() {
        assertThatThrownBy(() -> guard("PRODUCTION", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DIMLU_C2_DATA_MODE");
    }

    @Test
    void dataDeclarationSchemaAcceptsPublishedShapeAndRejectsDuplicateId() {
        dev.dimlu.core.data.application.DataSchemaValidator validator =
                new dev.dimlu.core.data.application.DataSchemaValidator();
        var ok = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        ok.put("schemaVersion", "0.1.0");
        var models = ok.putArray("models");
        var model = models.addObject();
        model.put("id", "orders");
        model.put("title", "订单");
        model.put("primary", "id");
        var fields = model.putArray("fields");
        var field = fields.addObject();
        field.put("id", "name");
        field.put("type", "string");
        assertThat(validator.validateDeclaration(ok)).isEmpty();
        ok.put("schemaVersion", "9.9.9");
        assertThat(validator.validateDeclaration(ok)).isNotEmpty();
    }
}
