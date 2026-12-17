package dev.dimlu.core.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.Base64;

import org.junit.jupiter.api.Test;

import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.vault.CredentialDecryptException;
import dev.dimlu.core.common.vault.CredentialVault;

/**
 * CredentialVault 单测（P4-SPEC-INTEGRATION §15，AC-INT-15/16/18/19）：
 * roundtrip、AAD 跨行必败（tamper = fail）、坏密文不产出明文、主密钥缺失/非法启动 fail-fast 指名
 * （E18）、双钥窗口回退解密（§15.6）。
 */
class CredentialVaultTest {

    private static final String TEST_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final String TEST_KEY_HEX =
            "3031323334353637383961626364656630313233343536373839616263646566";
    private static final String ALT_KEY = "0Zr6SpqKi5tuJvNPnLIuinYI/Lvu8nQNWW/dc8tTTPg=";
    private static final String T = "11111111-1111-1111-1111-111111111111";
    private static final String A = "22222222-2222-2222-2222-222222222222";
    private static final String C = "33333333-3333-3333-3333-333333333333";

    private static CredentialVault vault(String master, String previous) {
        DimluProperties props = new DimluProperties();
        props.getCredentials().setMasterKey(master);
        props.getCredentials().setMasterKeyPrevious(previous == null ? "" : previous);
        return new CredentialVault(props);
    }

    // ---- roundtrip（AC-INT-15）----

    @Test
    void encryptDecryptRoundtripPreservesPlaintext() {
        CredentialVault v = vault(TEST_KEY, null);
        String secret = "p@ssw0rd-连接密码-123";
        String cipher = v.encrypt(secret, T, A, C);
        assertThat(cipher).startsWith("v1.");
        assertThat(v.decrypt(cipher, T, A, C)).isEqualTo(secret);
    }

    @Test
    void cipherShapeIsVersionedNonceCipherAndNonceIsRandom() {
        CredentialVault v = vault(TEST_KEY, null);
        String c1 = v.encrypt("same", T, A, C);
        String c2 = v.encrypt("same", T, A, C);
        // 随机 nonce：同明文两次加密密文不同（无确定性泄露面）
        assertThat(c1).isNotEqualTo(c2);
        String[] parts = c1.split("\\.");
        assertThat(parts).hasSize(3);
        assertThat(Base64.getDecoder().decode(parts[1])).hasSize(12);
        // 明文不出现在密文载体
        assertThat(c1).doesNotContain("same");
    }

    // ---- AAD 绑定行身份（AC-INT-19：跨行密文替换必败）----

    @Test
    void cipherReusedOnAnotherConnectionFailsDecrypt() {
        CredentialVault v = vault(TEST_KEY, null);
        String cipher = v.encrypt("secret-a", T, A, C);
        // 把 A 连接的密文复制到 B 连接（同租户同 app 不同 connection）
        String otherConn = "44444444-4444-4444-4444-444444444444";
        assertThatThrownBy(() -> v.decrypt(cipher, T, A, otherConn))
                .isInstanceOf(CredentialDecryptException.class);
        // 跨 app / 跨租户同理
        assertThatThrownBy(() -> v.decrypt(cipher, T, "55555555-5555-5555-5555-555555555555", C))
                .isInstanceOf(CredentialDecryptException.class);
        assertThatThrownBy(() -> v.decrypt(cipher, "66666666-6666-6666-6666-666666666666", A, C))
                .isInstanceOf(CredentialDecryptException.class);
        // 原行仍可解（tamper 不破坏原数据）
        assertThat(v.decrypt(cipher, T, A, C)).isEqualTo("secret-a");
    }

    // ---- 坏密文（AC-INT-16 运行期半边：不静默兜底，不产出明文）----

    @Test
    void malformedOrTamperedCipherFailsWithoutPlaintext() {
        CredentialVault v = vault(TEST_KEY, null);
        for (String bad : new String[]{
                null, "", "v1", "v2.AAAA.BBBB", "v1.AAAA.BBBB", "not-a-cipher",
                "v1.//// ////.////"}) {
            assertThatThrownBy(() -> v.decrypt(bad, T, A, C))
                    .as("bad cipher: %s", bad)
                    .isInstanceOf(CredentialDecryptException.class);
        }
        // 密文位翻转（tag 校验必败）
        String cipher = v.encrypt("secret", T, A, C);
        char[] chars = cipher.toCharArray();
        chars[chars.length - 2] = chars[chars.length - 2] == 'A' ? 'B' : 'A';
        assertThatThrownBy(() -> v.decrypt(new String(chars), T, A, C))
                .isInstanceOf(CredentialDecryptException.class);
    }

    // ---- 主密钥缺失/非法 fail-fast（AC-INT-16 / E18）----

    @Test
    void missingMasterKeyFailsStartupNamingFieldAndFormat() {
        assertThatThrownBy(() -> vault("", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DIMLU_C2_CREDENTIALS_MASTER_KEY")
                .hasMessageContaining("32");
    }

    @Test
    void invalidMasterKeyFormatFailsStartupNamingField() {
        for (String bad : new String[]{"short", "zzzz-not-base64-or-hex-zzzz-not-base64-or-hex",
                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY", // 43 字符 base64（缺 padding）
                "30313233343536373839616263646566"}) { // hex 32 字符（16 字节，长度不足）
            assertThatThrownBy(() -> vault(bad, null))
                    .as("bad key: %s", bad)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("DIMLU_C2_CREDENTIALS_MASTER_KEY");
        }
    }

    @Test
    void acceptsBase64AndHexForms() {
        assertThatCode(() -> vault(TEST_KEY, null)).doesNotThrowAnyException();
        assertThatCode(() -> vault(TEST_KEY_HEX, null)).doesNotThrowAnyException();
        // base64 与 hex 同一密钥字节：互相可解
        CredentialVault b64 = vault(TEST_KEY, null);
        CredentialVault hex = vault(TEST_KEY_HEX, null);
        String cipher = b64.encrypt("cross-form", T, A, C);
        assertThat(hex.decrypt(cipher, T, A, C)).isEqualTo("cross-form");
    }

    // ---- 双钥窗口（§15.6，AC-INT-18）----

    @Test
    void dualKeyWindowDecryptsOldCipherWithPreviousKey() {
        // 轮换前：旧钥（current = OLD）加密的存量行
        CredentialVault oldVault = vault(TEST_KEY, null);
        String legacyCipher = oldVault.encrypt("legacy-secret", T, A, C);
        // 轮换窗口：新钥为 current、旧钥为 previous（旧钥值合法但与 TEST_KEY 不同）
        CredentialVault windowVault = vault(ALT_KEY, TEST_KEY);
        assertThat(windowVault.decrypt(legacyCipher, T, A, C)).isEqualTo("legacy-secret");
        // 窗口内新写入按新钥加密
        String newCipher = windowVault.encrypt("new-secret", T, A, C);
        assertThat(vault(ALT_KEY, null).decrypt(newCipher, T, A, C)).isEqualTo("new-secret");
        // 窗口关闭（旧钥移除）后，未重加密行 fail-fast 指名（不静默）
        CredentialVault closedVault = vault(ALT_KEY, null);
        assertThatThrownBy(() -> closedVault.decrypt(legacyCipher, T, A, C))
                .isInstanceOf(CredentialDecryptException.class);
    }

    @Test
    void invalidPreviousKeyAlsoFailsStartup() {
        assertThatThrownBy(() -> vault(TEST_KEY, "not-a-key"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS");
    }
}
