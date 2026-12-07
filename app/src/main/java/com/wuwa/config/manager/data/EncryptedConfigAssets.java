package com.wuwa.config.manager.data;

import android.content.Context;
import android.util.Base64;

import com.wuwa.config.manager.BuildConfig;
import com.wuwa.config.manager.model.QualityPreset;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Reads authenticated configuration assets generated for the current APK build. */
final class EncryptedConfigAssets {
    static final String OFFICIAL_ASSET_PATH = "secure_config/o.wcfg";

    private static final byte[] MAGIC = {'W', 'C', 'F', 'G', 1};
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;
    private static final int MAX_PAYLOAD_BYTES = 9 * 1024 * 1024;

    private EncryptedConfigAssets() {}

    /** Asset shared by the tiers that write GameUserSettings.ini. */
    static String commonAssetPath(String fileName) {
        String encryptedName;
        if (ConfigRepository.ENGINE_FILE.equals(fileName)) {
            encryptedName = "e.wcfg";
        } else if (ConfigRepository.DEVICE_PROFILE_FILE.equals(fileName)) {
            encryptedName = "d.wcfg";
        } else if (ConfigRepository.GAME_USER_SETTINGS_FILE.equals(fileName)) {
            encryptedName = "g.wcfg";
        } else {
            throw new IllegalArgumentException("Unsupported common preset file");
        }
        return "secure_config/p/common/" + encryptedName;
    }

    /** Assets owned by one tier: Engine.ini, DeviceProfiles.ini and UE4CommandLine.txt. */
    static String presetAssetPath(QualityPreset preset, String fileName) {
        if (preset == null || !preset.isAvailable()) {
            throw new IllegalArgumentException("Unsupported preset tier");
        }
        String encryptedName;
        if (ConfigRepository.ENGINE_FILE.equals(fileName)) {
            encryptedName = "e.wcfg";
        } else if (ConfigRepository.DEVICE_PROFILE_FILE.equals(fileName)) {
            encryptedName = "d.wcfg";
        } else if (ConfigRepository.COMMAND_LINE_FILE.equals(fileName)) {
            encryptedName = "c.wcfg";
        } else {
            throw new IllegalArgumentException("Unsupported tier preset file");
        }
        return "secure_config/p/" + preset.getId() + "/" + encryptedName;
    }

    static byte[] read(Context context, String assetPath) throws IOException {
        byte[] payload = readBoundedAsset(context, assetPath);
        byte[] key = reconstructBuildKey();
        try {
            return decryptPayload(payload, key, assetPath);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    static byte[] decryptPayload(byte[] payload, byte[] key, String assetPath)
            throws IOException {
        if (payload == null || key == null || key.length != KEY_BYTES
                || assetPath == null || payload.length < MAGIC.length + NONCE_BYTES + 16) {
            throw new IOException("Invalid encrypted config asset");
        }
        for (int index = 0; index < MAGIC.length; index++) {
            if (payload[index] != MAGIC[index]) {
                throw new IOException("Unsupported encrypted config format");
            }
        }

        byte[] nonce = Arrays.copyOfRange(
                payload, MAGIC.length, MAGIC.length + NONCE_BYTES);
        byte[] encrypted = Arrays.copyOfRange(
                payload, MAGIC.length + NONCE_BYTES, payload.length);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(
                    Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(assetPath.getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(encrypted);
        } catch (GeneralSecurityException error) {
            throw new IOException("Encrypted config authentication failed", error);
        } finally {
            Arrays.fill(nonce, (byte) 0);
            Arrays.fill(encrypted, (byte) 0);
        }
    }

    private static byte[] reconstructBuildKey() throws IOException {
        byte[] mask;
        byte[] wrapped;
        try {
            mask = Base64.decode(BuildConfig.CONFIG_KEY_MASK_B64, Base64.NO_WRAP);
            wrapped = Base64.decode(BuildConfig.CONFIG_KEY_WRAPPED_B64, Base64.NO_WRAP);
        } catch (IllegalArgumentException error) {
            throw new IOException("Invalid encrypted config key", error);
        }
        if (mask.length != KEY_BYTES || wrapped.length != KEY_BYTES) {
            Arrays.fill(mask, (byte) 0);
            Arrays.fill(wrapped, (byte) 0);
            throw new IOException("Invalid encrypted config key length");
        }
        byte[] key = new byte[KEY_BYTES];
        for (int index = 0; index < KEY_BYTES; index++) {
            key[index] = (byte) (mask[index] ^ wrapped[index]);
        }
        Arrays.fill(mask, (byte) 0);
        Arrays.fill(wrapped, (byte) 0);
        return key;
    }

    private static byte[] readBoundedAsset(Context context, String assetPath)
            throws IOException {
        try (InputStream input = context.getAssets().open(assetPath);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            while (true) {
                int count = input.read(buffer);
                if (count < 0) break;
                if (count == 0) continue;
                total += count;
                if (total > MAX_PAYLOAD_BYTES) {
                    throw new IOException("Encrypted config asset is too large");
                }
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }
}
