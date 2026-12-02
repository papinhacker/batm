package ru.vtb.core.common;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * Формат секретов ENC2: AES-256-GCM, ключ — PBKDF2 из -Dekey.
 * <pre>
 * ENC2:Base64( соль[16] | IV[12] | шифротекст + тег GCM[16] )
 * </pre>
 * <ul>
 *     <li>ключ AES: PBKDF2WithHmacSHA256(-Dekey, соль, {@value #ITERATIONS} итераций), 256 бит;</li>
 *     <li>соль и IV — случайные (SecureRandom) для каждого значения: одна и та же строка шифруется по-разному;</li>
 *     <li>тег GCM проверяет и ключ, и целостность: неверный ключ или изменённое значение — ошибка, а не мусор.</li>
 * </ul>
 * Тексты ошибок не содержат ни значения, ни ключа шифрования.
 */
public final class Enc2Cipher {

    public static final String PREFIX = "ENC2:";
    static final int ITERATIONS = 600_000;
    private static final int SALT_LENGTH = 16;
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BITS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();

    private Enc2Cipher() {
    }

    public static boolean isEnc2(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    /**
     * @return {@code ENC2:...}
     */
    public static String encrypt(String plain, String encryptionKey) {
        requireKey(encryptionKey);
        byte[] salt = random(SALT_LENGTH);
        byte[] iv = random(IV_LENGTH);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, deriveKey(encryptionKey, salt), new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] packed = ByteBuffer.allocate(salt.length + iv.length + encrypted.length)
                    .put(salt).put(iv).put(encrypted).array();
            return PREFIX + Base64.getEncoder().encodeToString(packed);
        } catch (GeneralSecurityException e) {
            throw new SecretException("Не удалось зашифровать значение в формате ENC2: " + e.getClass().getSimpleName(), e);
        }
    }

    /**
     * @param value {@code ENC2:...}
     * @throws SecretException неверный формат, неверный ключ или изменённое значение
     */
    public static String decrypt(String value, String encryptionKey) {
        requireKey(encryptionKey);
        if (!isEnc2(value)) {
            throw new SecretException("Значение не в формате ENC2 (нет префикса " + PREFIX + ")");
        }
        byte[] packed;
        try {
            packed = Base64.getDecoder().decode(value.substring(PREFIX.length()));
        } catch (IllegalArgumentException e) {
            throw new SecretException("Значение ENC2 повреждено: не Base64");
        }
        if (packed.length < SALT_LENGTH + IV_LENGTH + TAG_BITS / 8) {
            throw new SecretException("Значение ENC2 повреждено: слишком короткое");
        }
        byte[] salt = Arrays.copyOfRange(packed, 0, SALT_LENGTH);
        byte[] iv = Arrays.copyOfRange(packed, SALT_LENGTH, SALT_LENGTH + IV_LENGTH);
        byte[] encrypted = Arrays.copyOfRange(packed, SALT_LENGTH + IV_LENGTH, packed.length);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(encryptionKey, salt), new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (javax.crypto.AEADBadTagException e) {
            throw new SecretException("Не удалось расшифровать ENC2: неверный ключ -Dekey или изменённое значение", e);
        } catch (GeneralSecurityException e) {
            throw new SecretException("Не удалось расшифровать ENC2: " + e.getClass().getSimpleName(), e);
        }
    }

    private static SecretKeySpec deriveKey(String encryptionKey, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(encryptionKey.toCharArray(), salt, ITERATIONS, KEY_BITS);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return new SecretKeySpec(key, "AES");
        } finally {
            spec.clearPassword();
        }
    }

    private static void requireKey(String encryptionKey) {
        if (encryptionKey == null || encryptionKey.isEmpty()) {
            throw new SecretException("Не задан ключ шифрования -Dekey");
        }
    }

    private static byte[] random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }
}
