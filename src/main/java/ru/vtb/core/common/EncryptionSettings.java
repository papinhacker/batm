package ru.vtb.core.common;

import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.Key;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * Старый формат секретов (DES, ключ — байты -Dekey, без префикса). Только для чтения ещё не перешифрованных
 * значений и для SecretTool migrate; новые значения шифруются в ENC2 ({@link Enc2Cipher}).
 * <p>
 * Ошибки — {@link SecretException} без значения и ключа в тексте (раньше: Log.error со значением и null).
 */
public class EncryptionSettings {

    private static final String CIPHER = "DES";
    private final Key passwordSecretKey;

    private Cipher eCipher;
    private Cipher dCipher;

    public EncryptionSettings(String key) {
        if (key == null || key.isEmpty()) {
            throw new SecretException("Не задан ключ шифрования -Dekey");
        }
        passwordSecretKey = getKeyForText(key);
        init();
    }

    private void init() {
        try {
            eCipher = Cipher.getInstance(CIPHER);
            dCipher = Cipher.getInstance(CIPHER);
            eCipher.init(Cipher.ENCRYPT_MODE, passwordSecretKey);
            dCipher.init(Cipher.DECRYPT_MODE, passwordSecretKey);
        } catch (NoSuchPaddingException | NoSuchAlgorithmException | InvalidKeyException e) {
            // текст InvalidKeyException не содержит ключа
            throw new SecretException("Не удалось проинициализировать шифрование DES: " + e.getMessage(), e);
        }
    }

    public String encryptString(String stringToEncrypt) {
        try {
            byte[] bytes = stringToEncrypt.getBytes(StandardCharsets.UTF_8);
            byte[] cipherTextBytes = eCipher.doFinal(bytes);
            return new String(Base64.getEncoder().encode(cipherTextBytes), StandardCharsets.UTF_8);
        } catch (IllegalBlockSizeException | BadPaddingException e) {
            throw new SecretException("Не удалось зашифровать значение DES: " + e.getClass().getSimpleName(), e);
        }
    }

    /**
     * @throws SecretException значение не Base64, не DES или зашифровано другим ключом
     */
    public String decryptString(String stringToDecrypt) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(stringToDecrypt);
        } catch (IllegalArgumentException e) {
            throw new SecretException("Значение DES повреждено: не Base64");
        }
        try {
            byte[] cipherTextBytes = dCipher.doFinal(bytes);
            return new String(cipherTextBytes, StandardCharsets.UTF_8);
        } catch (IllegalBlockSizeException | BadPaddingException e) {
            throw new SecretException("Не удалось расшифровать DES: неверный ключ -Dekey или повреждённое значение ("
                    + e.getClass().getSimpleName() + ")", e);
        }
    }

    private SecretKey getKeyForText(String secretText) {
        byte[] keyBytes = secretText.getBytes(StandardCharsets.UTF_8);
        return new SecretKeySpec(keyBytes, CIPHER);
    }
}
