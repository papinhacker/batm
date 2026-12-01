package ru.vtb.selftest.secrets;

import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import ru.vtb.core.common.Enc2Cipher;
import ru.vtb.core.common.EncryptionSettings;
import ru.vtb.core.common.SecretException;
import ru.vtb.core.common.Secrets;

import java.util.*;

import static org.testng.Assert.*;

/**
 * Получение секретов: приоритет AT_* → ENC2 → DES, ENC2 по кругу, чтение старого DES, тексты ошибок без секретов.
 * Ключи шифрования — тестовые.
 */
public class SecretsTest {

    /** Тестовый ключ (для DES — ровно 8 байт) */
    private static final String TEST_KEY = "selftst1";
    private static final String PLAIN = "legacy-Пароль-1";
    /** PLAIN, зашифрованный стандартным Cipher("DES") (DES/ECB/PKCS5Padding) ключом TEST_KEY — эталон старого формата */
    private static final String DES_VECTOR = "KAMyUQrF/nV9bUkilbTab1Luxd0cYTCe";

    private final Map<String, String> env = new HashMap<>();
    private final List<String> infos = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();
    private String ekey;
    private Secrets secrets;

    @BeforeMethod
    public void setUp() {
        env.clear();
        infos.clear();
        warnings.clear();
        ekey = TEST_KEY;
        secrets = new Secrets(env::get, () -> ekey, infos::add, warnings::add);
    }

    @Test(groups = {"selftest"}, description = "Имя переменной: AT_ + ключ в верхнем регистре, точки и запятая -> _")
    public void envName() {
        assertEquals(Secrets.envName("db.batm.bin.password"), "AT_DB_BATM_BIN_PASSWORD");
        assertEquals(Secrets.envName("db.batm.sior,product.acc.password"), "AT_DB_BATM_SIOR_PRODUCT_ACC_PASSWORD");
        assertEquals(Secrets.envName("kafka.batm.ssl.truststore.password"), "AT_KAFKA_BATM_SSL_TRUSTSTORE_PASSWORD");
    }

    @Test(groups = {"selftest"}, description = "Приоритет: переменная окружения > ENC2 > DES")
    public void priority() {
        String enc2 = Enc2Cipher.encrypt("from-enc2", TEST_KEY);
        assertEquals(secrets.resolve("db.password", DES_VECTOR), PLAIN, "DES");
        assertEquals(secrets.resolve("db.password", enc2), "from-enc2", "ENC2");

        env.put("AT_DB_PASSWORD", "from-env");
        assertEquals(secrets.resolve("db.password", enc2), "from-env");
        assertEquals(secrets.resolve("db.password", DES_VECTOR), "from-env");
        assertEquals(secrets.resolve("db.password", null), "from-env", "переменная работает и без ключа в properties");
        ekey = null;
        assertEquals(secrets.resolve("db.password", enc2), "from-env", "переменной не нужен -Dekey");
        assertTrue(infos.contains("Секрет 'db.password' взят из переменной окружения AT_DB_PASSWORD"), infos.toString());
        assertTrue(infos.stream().noneMatch(m -> m.contains("from-env")), "значение переменной не логируется");
    }

    @Test(groups = {"selftest"}, description = "Пустая переменная окружения не переопределяет; нет значения — null")
    public void emptyEnvAndMissingValue() {
        env.put("AT_DB_PASSWORD", "");
        assertEquals(secrets.resolve("db.password", DES_VECTOR), PLAIN);
        assertNull(secrets.resolve("db.password", null));
        assertEquals(secrets.resolve("db.password", ""), "");
    }

    @Test(groups = {"selftest"}, description = "ENC2: шифрование по кругу, кириллица и пустая строка; случайные IV и соль")
    public void enc2RoundTrip() {
        for (String value : List.of("p@ss", "Пароль с пробелом", "", "x".repeat(500))) {
            String encrypted = Enc2Cipher.encrypt(value, TEST_KEY);
            assertTrue(encrypted.startsWith("ENC2:"), encrypted);
            assertFalse(encrypted.contains(value.isEmpty() ? "\u0000" : value));
            assertEquals(Enc2Cipher.decrypt(encrypted, TEST_KEY), value);
            assertEquals(secrets.resolve("s3.secret.key", encrypted), value);
        }
        assertNotEquals(Enc2Cipher.encrypt("same", TEST_KEY), Enc2Cipher.encrypt("same", TEST_KEY));
        assertEquals(Enc2Cipher.decrypt(Enc2Cipher.encrypt("long-key", "a much longer key than eight bytes"),
                "a much longer key than eight bytes"), "long-key");
        assertTrue(warnings.isEmpty(), "ENC2 без предупреждений: " + warnings);
    }

    @Test(groups = {"selftest"}, description = "ENC2: неверный ключ, изменённый байт, обрезанное значение — ошибка с ключом, без значений")
    public void enc2Failures() {
        String secret = "top-secret-value";
        String encrypted = Enc2Cipher.encrypt(secret, TEST_KEY);
        ekey = "wrong-key";
        assertNoLeak(expectThrows(SecretException.class, () -> secrets.resolve("db.password", encrypted)),
                "db.password", "ENC2", secret, encrypted);

        ekey = TEST_KEY;
        byte[] packed = Base64.getDecoder().decode(encrypted.substring(5));
        packed[packed.length - 1] ^= 1;
        String tampered = "ENC2:" + Base64.getEncoder().encodeToString(packed);
        assertNoLeak(expectThrows(SecretException.class, () -> secrets.resolve("db.password", tampered)),
                "db.password", "ENC2", secret, tampered);
        assertNoLeak(expectThrows(SecretException.class, () -> secrets.resolve("db.password", "ENC2:AAAA")),
                "db.password", "ENC2", secret, "ENC2:AAAA");
        assertNoLeak(expectThrows(SecretException.class, () -> secrets.resolve("db.password", "ENC2:not base64!")),
                "db.password", "ENC2", secret, "not base64!");
    }

    @Test(groups = {"selftest"}, description = "Старый DES: эталонное значение тестовым ключом читается, предупреждение один раз на ключ")
    public void legacyDes() {
        assertEquals(new EncryptionSettings(TEST_KEY).decryptString(DES_VECTOR), PLAIN, "алгоритм DES не изменился");
        assertEquals(new EncryptionSettings(TEST_KEY).encryptString(PLAIN), DES_VECTOR);
        assertEquals(secrets.resolve("db.password", DES_VECTOR), PLAIN);
        assertEquals(secrets.resolve("db.password", DES_VECTOR), PLAIN);
        assertEquals(secrets.resolve("smtp.password", DES_VECTOR), PLAIN);
        assertEquals(warnings.size(), 2, warnings.toString());
        assertTrue(warnings.get(0).startsWith("Секрет 'db.password' зашифрован в старом формате DES"), warnings.get(0));
        assertTrue(warnings.stream().noneMatch(w -> w.contains(PLAIN) || w.contains(DES_VECTOR)), warnings.toString());
    }

    @Test(groups = {"selftest"}, description = "Старый DES: неверный ключ или не DES — ошибка с именем ключа, а не null и не значение")
    public void legacyDesFailures() {
        ekey = "wrongkey";
        assertNoLeak(expectThrows(SecretException.class, () -> secrets.resolve("s3.access.key", DES_VECTOR)),
                "s3.access.key", "DES", PLAIN, DES_VECTOR);
        ekey = TEST_KEY;
        String notDes = Base64.getEncoder().encodeToString(new byte[5]);
        assertNoLeak(expectThrows(SecretException.class, () -> secrets.resolve("s3.access.key", notDes)),
                "s3.access.key", "DES", PLAIN, notDes);
        assertNoLeak(expectThrows(SecretException.class, () -> secrets.resolve("s3.access.key", "plain text password")),
                "s3.access.key", "DES", PLAIN, "plain text password");
    }

    @Test(groups = {"selftest"}, description = "Зашифрованное значение без -Dekey — ошибка с ключом и подсказкой про AT_*")
    public void missingEncryptionKey() {
        ekey = null;
        SecretException e = expectThrows(SecretException.class, () -> secrets.resolve("db.batm.bin.password", DES_VECTOR));
        assertEquals(e.getMessage(), "Для секрета 'db.batm.bin.password' не задан ключ шифрования -Dekey "
                + "(или задайте переменную окружения AT_DB_BATM_BIN_PASSWORD)");
        ekey = "";
        expectThrows(SecretException.class, () -> secrets.resolve("db.batm.bin.password", Enc2Cipher.encrypt("x", TEST_KEY)));
    }

    /**
     * Текст ошибки (и всех причин) называет ключ и формат, но не содержит значения, шифротекста и ключа шифрования.
     */
    private void assertNoLeak(SecretException e, String key, String format, String... forbidden) {
        assertTrue(e.getMessage().startsWith("Секрет '%s' (".formatted(key)), e.getMessage());
        assertTrue(e.getMessage().contains(format), e.getMessage());
        for (Throwable t = e; t != null; t = t.getCause()) {
            String message = String.valueOf(t.getMessage());
            for (String value : forbidden) {
                assertFalse(message.contains(value), "в тексте ошибки значение: " + message);
            }
            assertFalse(message.contains(TEST_KEY) || message.contains("wrong-key") || message.contains("wrongkey"),
                    "в тексте ошибки ключ шифрования: " + message);
        }
    }
}
