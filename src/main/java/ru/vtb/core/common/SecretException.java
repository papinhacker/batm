package ru.vtb.core.common;

/**
 * Секрет не удалось получить или расшифровать. Текст содержит имя ключа и причину, но никогда не значение,
 * шифротекст или ключ шифрования.
 */
public class SecretException extends RuntimeException {

    public SecretException(String message) {
        super(message);
    }

    public SecretException(String message, Throwable cause) {
        super(message, cause);
    }
}
