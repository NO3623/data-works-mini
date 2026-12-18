package com.dwm.connection;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import org.springframework.stereotype.Service;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

@Service
public class ConnectionCryptoService {

    private static final int IV_LENGTH = 12;
    private static final int KEY_LENGTH = 32;
    private static final int TAG_BITS = 128;

    private final byte[] masterKey;
    private final byte[] previousKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public ConnectionCryptoService(DwmProperties properties) {
        this.masterKey = decodeAndValidate(properties.getCrypto().getMasterKey(), "dwm.crypto.master-key");
        String previous = properties.getCrypto().getPreviousKey();
        this.previousKey = previous == null || previous.isBlank()
                ? null
                : decodeAndValidate(previous, "dwm.crypto.previous-key");
    }

    public String encrypt(Long teamId, int keyVersion, String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return null;
        }
        byte[] keyBytes = deriveDataKey(masterKey, teamId, keyVersion);
        try {
            byte[] iv = new byte[IV_LENGTH];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertext, 0, combined, iv.length, ciphertext.length);
            return Base64.getEncoder().encodeToString(combined);
        } catch (GeneralSecurityException ex) {
            throw new DwmException(ErrorCode.INTERNAL_ERROR, "凭据加密失败");
        } finally {
            Arrays.fill(keyBytes, (byte) 0);
        }
    }

    public String decrypt(Long teamId, int keyVersion, String ciphertext) {
        if (ciphertext == null || ciphertext.isBlank()) {
            return null;
        }
        byte[] combined;
        try {
            combined = Base64.getDecoder().decode(ciphertext);
        } catch (IllegalArgumentException ex) {
            throw new DwmException(ErrorCode.INTERNAL_ERROR, "凭据解密失败");
        }
        if (combined.length <= IV_LENGTH) {
            throw new DwmException(ErrorCode.INTERNAL_ERROR, "凭据解密失败");
        }
        byte[] iv = Arrays.copyOfRange(combined, 0, IV_LENGTH);
        byte[] encrypted = Arrays.copyOfRange(combined, IV_LENGTH, combined.length);

        String current = decryptWithKey(masterKey, teamId, keyVersion, iv, encrypted);
        if (current != null) {
            return current;
        }
        if (previousKey != null) {
            String previous = decryptWithKey(previousKey, teamId, keyVersion, iv, encrypted);
            if (previous != null) {
                return previous;
            }
        }
        throw new DwmException(ErrorCode.INTERNAL_ERROR, "凭据解密失败");
    }

    private String decryptWithKey(byte[] master, Long teamId, int keyVersion, byte[] iv, byte[] encrypted) {
        byte[] keyBytes = deriveDataKey(master, teamId, keyVersion);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (AEADBadTagException ex) {
            return null;
        } catch (GeneralSecurityException ex) {
            return null;
        } finally {
            Arrays.fill(keyBytes, (byte) 0);
        }
    }

    private byte[] deriveDataKey(byte[] master, Long teamId, int keyVersion) {
        if (keyVersion < 1) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "key_version 不合法");
        }
        byte[] salt = Hkdf.bytes(String.valueOf(teamId));
        byte[] info = Hkdf.bytes("dwm:cluster_connection:v" + keyVersion);
        return Hkdf.derive(master, salt, info, KEY_LENGTH);
    }

    private byte[] decodeAndValidate(String encoded, String propertyName) {
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(propertyName + " must be valid Base64");
        }
        if (decoded.length != KEY_LENGTH) {
            throw new IllegalStateException(propertyName + " must decode to 32 bytes");
        }
        return decoded;
    }
}
