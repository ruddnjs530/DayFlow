package com.dayflow.integration.google;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
public class GoogleCredentials {

    static final SecureRandom RANDOM = new SecureRandom();
    private static final int IV_LENGTH = 12;
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;
    private final SecretKeySpec key;

    GoogleCredentials(@Value("${dayflow.google.client-id:}") String clientId,
                      @Value("${dayflow.google.client-secret:}") String clientSecret,
                      @Value("${dayflow.google.redirect-uri:}") String redirectUri,
                      @Value("${dayflow.google.encryption-key:}") String encryptionKey) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.redirectUri = redirectUri;
        this.key = clientId.isBlank() || clientSecret.isBlank() || redirectUri.isBlank() || encryptionKey.isBlank()
                ? null : readKey(encryptionKey);
    }

    private static SecretKeySpec readKey(String value) {
        try {
            byte[] bytes = Base64.getDecoder().decode(value);
            if (bytes.length == 32) {
                return new SecretKeySpec(bytes, "AES");
            }
        } catch (IllegalArgumentException ignored) {
            // Report only the expected format.
        }
        throw new IllegalArgumentException("GOOGLE_TOKEN_ENCRYPTION_KEY must be a Base64-encoded 32-byte key.");
    }

    public boolean configured() { return key != null; }

    String clientId() { return clientId; }

    String clientSecret() { return clientSecret; }

    String redirectUri() { return redirectUri; }

    String encrypt(String refreshToken, long userId) {
        byte[] iv = new byte[IV_LENGTH];
        RANDOM.nextBytes(iv);
        byte[] ciphertext = crypt(Cipher.ENCRYPT_MODE, iv, refreshToken.getBytes(UTF_8), userId);
        var encoder = Base64.getEncoder();
        return encoder.encodeToString(iv) + "." + encoder.encodeToString(ciphertext);
    }

    String decrypt(String value, long userId) {
        try {
            var parts = value.split("\\.", 2);
            var decoder = Base64.getDecoder();
            return new String(crypt(Cipher.DECRYPT_MODE, decoder.decode(parts[0]), decoder.decode(parts[1]), userId), UTF_8);
        } catch (IllegalArgumentException | IndexOutOfBoundsException ex) {
            throw new GoogleCalendarClient.Failure(0);
        }
    }

    private byte[] crypt(int mode, byte[] iv, byte[] input, long userId) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, iv));
            cipher.updateAAD(Long.toString(userId).getBytes(UTF_8));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException ex) {
            throw new GoogleCalendarClient.Failure(0);
        }
    }
}
