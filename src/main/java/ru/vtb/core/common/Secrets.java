package ru.vtb.core.common;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Получение секрета по ключу properties. Порядок источников:
 * <ol>
 *     <li>переменная окружения {@code AT_<КЛЮЧ>} ({@link #envName}): ключ в верхнем регистре, всё, кроме букв
 *     и цифр (точки, запятая), — {@code _}. Необязательное переопределение: учитывается, если непустая, даже когда
 *     ключа нет в properties;</li>
 *     <li>значение properties с префиксом {@code ENC2:} — AES-256-GCM ({@link Enc2Cipher}), ключ из -Dekey;</li>
 *     <li>иначе — старый DES ({@link EncryptionSettings}), ключ из -Dekey; предупреждение один раз на ключ.</li>
 * </ol>
 * Нет значения в properties (и нет переменной) — null. Ошибка — {@link SecretException} с именем ключа;
 * в логи и тексты ошибок не попадают ни значение, ни шифротекст, ни -Dekey.
 */
public final class Secrets {

    public static final String ENV_PREFIX = "AT_";
    public static final String KEY_PROPERTY = "ekey";

    private static final Secrets DEFAULT = new Secrets(System::getenv, () -> System.getProperty(KEY_PROPERTY),
            Log::info, Log::warning);

    private final Function<String, String> environment;
    private final Supplier<String> encryptionKey;
    private final Consumer<String> info;
    private final Consumer<String> warning;
    private final Set<String> warnedLegacyKeys = ConcurrentHashMap.newKeySet();

    /**
     * Для офлайн-тестов: своё окружение, свой -Dekey и свои логи.
     */
    public Secrets(Function<String, String> environment, Supplier<String> encryptionKey,
                   Consumer<String> info, Consumer<String> warning) {
        this.environment = Objects.requireNonNull(environment);
        this.encryptionKey = Objects.requireNonNull(encryptionKey);
        this.info = Objects.requireNonNull(info);
        this.warning = Objects.requireNonNull(warning);
    }

    /**
     * Секрет из окружения процесса и -Dekey.
     */
    public static String get(String key, String rawValue) {
        return DEFAULT.resolve(key, rawValue);
    }

    /**
     * @return имя переменной окружения ключа: {@code db.batm.sior,product.acc.password}
     * → {@code AT_DB_BATM_SIOR_PRODUCT_ACC_PASSWORD}
     */
    public static String envName(String key) {
        return ENV_PREFIX + key.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_");
    }

    /**
     * @param key      ключ properties (для переменной окружения и текста ошибок)
     * @param rawValue значение из properties (зашифрованное) или null
     * @return секрет; null — нет ни переменной, ни значения
     */
    public String resolve(String key, String rawValue) {
        Objects.requireNonNull(key, "key");
        String envName = envName(key);
        String fromEnvironment = environment.apply(envName);
        if (fromEnvironment != null && !fromEnvironment.isEmpty()) {
            info.accept("Секрет '%s' взят из переменной окружения %s".formatted(key, envName));
            return fromEnvironment;
        }
        if (rawValue == null || rawValue.isEmpty()) {
            return rawValue;
        }
        String ekey = encryptionKey.get();
        if (ekey == null || ekey.isEmpty()) {
            throw new SecretException("Для секрета '%s' не задан ключ шифрования -D%s (или задайте переменную окружения %s)"
                    .formatted(key, KEY_PROPERTY, envName));
        }
        if (Enc2Cipher.isEnc2(rawValue)) {
            try {
                return Enc2Cipher.decrypt(rawValue, ekey);
            } catch (SecretException e) {
                throw new SecretException("Секрет '%s' (ENC2) не расшифрован: %s".formatted(key, e.getMessage()), e);
            }
        }
        String plain;
        try {
            plain = new EncryptionSettings(ekey).decryptString(rawValue);
        } catch (SecretException e) {
            throw new SecretException("Секрет '%s' (старый формат DES) не расшифрован: %s".formatted(key, e.getMessage()), e);
        }
        if (warnedLegacyKeys.add(key)) {
            warning.accept(("Секрет '%s' зашифрован в старом формате DES — перешифруйте файл свойств: "
                    + "ru.vtb.tools.SecretTool migrate <файл.properties> (docs/preprod-migration.md)").formatted(key));
        }
        return plain;
    }
}
