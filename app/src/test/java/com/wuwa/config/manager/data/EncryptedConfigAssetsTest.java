package com.wuwa.config.manager.data;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class EncryptedConfigAssetsTest {
    private static final byte[] KEY = new byte[32];
    private static final String ASSET_PATH = "secure_config/p/low/e.wcfg";

    @Test
    public void decryptsAuthenticatedPayload() throws Exception {
        byte[] plaintext = "[SystemSettings]\nr.Test=1\n"
                .getBytes(StandardCharsets.UTF_8);
        byte[] payload = encrypt(plaintext, ASSET_PATH);

        assertArrayEquals(
                plaintext,
                EncryptedConfigAssets.decryptPayload(payload, KEY, ASSET_PATH));
    }

    @Test
    public void rejectsModifiedCiphertext() throws Exception {
        byte[] payload = encrypt("protected".getBytes(StandardCharsets.UTF_8), ASSET_PATH);
        payload[payload.length - 1] ^= 1;

        expectFailure(payload, ASSET_PATH);
    }

    @Test
    public void rejectsAssetMovedToDifferentPath() throws Exception {
        byte[] payload = encrypt("protected".getBytes(StandardCharsets.UTF_8), ASSET_PATH);

        expectFailure(payload, "secure_config/p/high/e.wcfg");
    }

    private static void expectFailure(byte[] payload, String assetPath) {
        try {
            EncryptedConfigAssets.decryptPayload(payload, KEY, assetPath);
            fail("Encrypted asset should have been rejected");
        } catch (IOException expected) {
            // Expected: AES-GCM authenticates both ciphertext and its APK asset path.
        }
    }

    private static byte[] encrypt(byte[] plaintext, String assetPath)
            throws GeneralSecurityException {
        byte[] nonce = new byte[12];
        Arrays.fill(nonce, (byte) 7);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(
                Cipher.ENCRYPT_MODE,
                new SecretKeySpec(KEY, "AES"),
                new GCMParameterSpec(128, nonce));
        cipher.updateAAD(assetPath.getBytes(StandardCharsets.UTF_8));
        byte[] encrypted = cipher.doFinal(plaintext);
        byte[] payload = new byte[5 + nonce.length + encrypted.length];
        payload[0] = 'W';
        payload[1] = 'C';
        payload[2] = 'F';
        payload[3] = 'G';
        payload[4] = 1;
        System.arraycopy(nonce, 0, payload, 5, nonce.length);
        System.arraycopy(encrypted, 0, payload, 5 + nonce.length, encrypted.length);
        return payload;
    }
}
