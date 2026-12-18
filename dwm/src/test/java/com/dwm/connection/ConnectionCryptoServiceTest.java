package com.dwm.connection;

import com.dwm.config.DwmProperties;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class ConnectionCryptoServiceTest {

    private static final String KEY_A = base64("0123456789abcdef0123456789abcdef");
    private static final String KEY_B = base64("abcdefghijklmnopqrstuvwxyzABCDEF");

    @Test
    void roundTripsWithSameTeamAndVersion() {
        ConnectionCryptoService service = service(KEY_A, null);

        String ciphertext = service.encrypt(11L, 1, "Plain@123");
        assertThat(ciphertext).isNotEqualTo("Plain@123");
        assertThat(service.decrypt(11L, 1, ciphertext)).isEqualTo("Plain@123");
    }

    @Test
    void differentTeamDerivesDifferentKey() {
        ConnectionCryptoService service = service(KEY_A, null);

        String teamOne = service.encrypt(1L, 1, "Plain@123");
        String teamTwo = service.encrypt(2L, 1, "Plain@123");
        assertThat(teamOne).isNotEqualTo(teamTwo);
    }

    @Test
    void randomIvProducesDifferentCiphertext() {
        ConnectionCryptoService service = service(KEY_A, null);

        String first = service.encrypt(11L, 1, "Plain@123");
        String second = service.encrypt(11L, 1, "Plain@123");
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void differentKeyVersionDerivesDifferentKey() {
        ConnectionCryptoService service = service(KEY_A, null);

        String v1 = service.encrypt(11L, 1, "Plain@123");
        String v2 = service.encrypt(11L, 2, "Plain@123");
        assertThat(v1).isNotEqualTo(v2);
        assertThat(service.decrypt(11L, 2, v2)).isEqualTo("Plain@123");
    }

    @Test
    void previousMasterKeyCanDecryptOldCiphertext() {
        String oldCiphertext = service(KEY_A, null).encrypt(11L, 1, "Plain@123");

        ConnectionCryptoService rotated = service(KEY_B, KEY_A);
        assertThat(rotated.decrypt(11L, 1, oldCiphertext)).isEqualTo("Plain@123");
    }

    private static ConnectionCryptoService service(String masterKey, String previousKey) {
        DwmProperties properties = new DwmProperties();
        properties.getCrypto().setMasterKey(masterKey);
        properties.getCrypto().setPreviousKey(previousKey == null ? "" : previousKey);
        return new ConnectionCryptoService(properties);
    }

    private static String base64(String raw) {
        return Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }
}
