package com.blockandsole.auth;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM for authenticator secrets. The key comes from {@code MFA_ENCRYPTION_KEY} (32 random
 * bytes, base64), never from the database, so a database copy alone cannot produce codes. Each value
 * stores its own random 12-byte IV; GCM also detects tampering.
 */
@Component
class SecretCipher {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    SecretCipher(AuthProperties properties) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(properties.mfaEncryptionKey());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("app.auth.mfa-encryption-key must be base64", e);
        }
        if (raw.length != 32) {
            throw new IllegalStateException("app.auth.mfa-encryption-key must decode to 32 bytes");
        }
        this.key = new SecretKeySpec(raw, "AES");
    }

    String encrypt(byte[] plain) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] sealed = cipher.doFinal(plain);
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + sealed.length).put(iv).put(sealed).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not encrypt", e);
        }
    }

    byte[] decrypt(String stored) {
        try {
            byte[] all = Base64.getDecoder().decode(stored);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
            return cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not decrypt an authenticator secret (wrong MFA_ENCRYPTION_KEY?)", e);
        }
    }
}
