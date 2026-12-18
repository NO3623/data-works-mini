package com.dwm.connection;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

final class Hkdf {

    private static final String HMAC = "HmacSHA256";
    private static final int HASH_LENGTH = 32;

    private Hkdf() {
    }

    static byte[] derive(byte[] ikm, byte[] salt, byte[] info, int length) {
        if (length <= 0 || length > 255 * HASH_LENGTH) {
            throw new IllegalArgumentException("Invalid HKDF output length");
        }
        try {
            byte[] effectiveSalt = salt == null || salt.length == 0 ? new byte[HASH_LENGTH] : salt;
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(effectiveSalt, HMAC));
            byte[] prk = mac.doFinal(ikm);

            ByteArrayOutputStream output = new ByteArrayOutputStream(length);
            byte[] block = new byte[0];
            int counter = 1;
            while (output.size() < length) {
                mac.init(new SecretKeySpec(prk, HMAC));
                mac.update(block);
                mac.update(info == null ? new byte[0] : info);
                mac.update((byte) counter);
                block = mac.doFinal();
                int take = Math.min(block.length, length - output.size());
                output.write(block, 0, take);
                counter++;
            }
            return output.toByteArray();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HKDF is unavailable", ex);
        }
    }

    static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
