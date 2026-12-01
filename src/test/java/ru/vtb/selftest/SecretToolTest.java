package ru.vtb.selftest;

import org.apache.commons.lang3.RandomStringUtils;
import org.testng.annotations.Test;
import ru.vtb.core.common.Enc2Cipher;
import ru.vtb.core.common.EncryptionSettings;
import ru.vtb.core.common.SecretException;
import ru.vtb.tools.SecretTool;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

import static org.testng.Assert.*;

/**
 * SecretTool: encrypt -> decrypt возвращает исходную строку; ошибки ввода дают понятный текст.
 * Ключ и строка генерируются в тесте (DES — ключ из 8 байт).
 */
public class SecretToolTest {

    private static final String KEY = RandomStringUtils.insecure().nextAlphanumeric(8);

    @Test(groups = {"selftest"}, description = "encrypt -> decrypt возвращает исходную строку")
    public void roundTrip() {
        String value = "value-" + RandomStringUtils.insecure().nextAlphanumeric(20);
        String encrypted = SecretTool.run("encrypt", value, KEY);
        assertNotEquals(encrypted, value);
        assertEquals(SecretTool.run("decrypt", encrypted, KEY), value);
    }

    @Test(groups = {"selftest"}, description = "Без ключа — понятная ошибка с подсказкой про -Dekey")
    public void missingKeyFails() {
        IllegalArgumentException e = expectThrows(IllegalArgumentException.class, () -> SecretTool.run("encrypt", "x", null));
        assertTrue(e.getMessage().contains("-Dekey=<ключ>"), e.getMessage());
        expectThrows(IllegalArgumentException.class, () -> SecretTool.run("encrypt", "x", ""));
    }

    @Test(groups = {"selftest"}, description = "Неизвестная команда — понятная ошибка")
    public void unknownCommandFails() {
        IllegalArgumentException e = expectThrows(IllegalArgumentException.class, () -> SecretTool.run("hash", "x", KEY));
        assertTrue(e.getMessage().startsWith("Неизвестная команда 'hash'"), e.getMessage());
    }

    @Test(groups = {"selftest"}, description = "Неверное число аргументов main — понятная ошибка")
    public void wrongArgumentCountFails() {
        IllegalArgumentException e = expectThrows(IllegalArgumentException.class, () -> SecretTool.main(new String[]{"encrypt"}));
        assertTrue(e.getMessage().startsWith("Ожидается 2 аргумента, передано 1"), e.getMessage());
        expectThrows(IllegalArgumentException.class, () -> SecretTool.main(new String[0]));
    }

    @Test(groups = {"selftest"}, description = "Нерасшифровываемая строка — SecretException без значения, а не null")
    public void decryptGarbageFails() {
        // Base64 от 5 байт: длина не кратна блоку DES (8) -> IllegalBlockSizeException внутри EncryptionSettings
        String notABlock = java.util.Base64.getEncoder().encodeToString(new byte[5]);
        SecretException e = expectThrows(SecretException.class, () -> SecretTool.run("decrypt", notABlock, KEY));
        assertFalse(e.getMessage().contains(notABlock), e.getMessage());
    }

    @Test(groups = {"selftest"}, description = "encrypt даёт ENC2, decrypt понимает ENC2 и старый DES")
    public void encryptIsEnc2AndDecryptReadsBoth() {
        String encrypted = SecretTool.run("encrypt", "value-1", KEY);
        assertTrue(encrypted.startsWith("ENC2:"), encrypted);
        assertEquals(SecretTool.run("decrypt", encrypted, KEY), "value-1");
        String legacy = new EncryptionSettings(KEY).encryptString("value-2");
        assertEquals(SecretTool.run("decrypt", legacy, KEY), "value-2");
    }

    @Test(groups = {"selftest"}, description = "migrate: DES -> ENC2 только у секретов, остальное байт в байт, исходник не тронут")
    public void migrateRewritesOnlySecrets() throws Exception {
        EncryptionSettings des = new EncryptionSettings(KEY);
        String alreadyEnc2 = Enc2Cipher.encrypt("kept", KEY);
        String original = String.join("\r\n",
                "# комментарий: db.password=не трогать",
                "base.page.uri=https://host:8080/path",
                "db.password=" + des.encryptString("db-secret"),
                "db.batm.sior,product.acc.password = " + des.encryptString("comma-secret"),
                "s3.access.key:" + des.encryptString("ak"),
                "s3.secret.key=" + des.encryptString("sk"),
                "kafka.batm.ssl.truststore.password=" + alreadyEnc2,
                "kafka.uasp.ssl.truststore.password=",
                "custom.token=" + des.encryptString("forgotten"),
                "",
                "! другой комментарий",
                "s3.port=9000") + "\r\n";
        Path dir = Files.createTempDirectory("migrate");
        Path file = dir.resolve("preprod.properties");
        Files.writeString(file, original, StandardCharsets.UTF_8);

        SecretTool.Migration migration = SecretTool.migrate(file, KEY);

        assertEquals(Files.readString(file, StandardCharsets.UTF_8), original, "исходный файл не меняется");
        assertEquals(migration.migrated(), List.of("db.password", "db.batm.sior,product.acc.password", "s3.access.key", "s3.secret.key"));
        assertEquals(migration.alreadyEnc2(), List.of("kafka.batm.ssl.truststore.password"));
        assertEquals(migration.suspicious(), List.of("custom.token"));
        String report = migration.report();
        for (String plain : List.of("db-secret", "comma-secret", "ak", "sk", "forgotten", "kept")) {
            assertFalse(report.contains("=" + plain) || report.contains(" " + plain + "\n"), report);
        }

        String migrated = Files.readString(migration.target(), StandardCharsets.UTF_8);
        String[] before = original.split("\r\n", -1);
        String[] after = migrated.split("\r\n", -1);
        assertEquals(after.length, before.length, "переводы строк \\r\\n сохранены");
        Properties props = new Properties();
        props.load(new StringReader(migrated));
        assertEquals(Enc2Cipher.decrypt(props.getProperty("db.password"), KEY), "db-secret");
        assertEquals(Enc2Cipher.decrypt(props.getProperty("db.batm.sior,product.acc.password"), KEY), "comma-secret");
        assertEquals(Enc2Cipher.decrypt(props.getProperty("s3.access.key"), KEY), "ak");
        assertEquals(Enc2Cipher.decrypt(props.getProperty("s3.secret.key"), KEY), "sk");
        assertTrue(after[3].startsWith("db.batm.sior,product.acc.password = ENC2:"), "разделитель сохранён: " + after[3]);
        assertTrue(after[4].startsWith("s3.access.key:ENC2:"), after[4]);
        for (int i : new int[]{0, 1, 6, 7, 8, 9, 10, 11}) {
            assertEquals(after[i], before[i], "строка " + i + " без изменений");
        }

        IllegalStateException again = expectThrows(IllegalStateException.class, () -> SecretTool.migrate(file, KEY));
        assertTrue(again.getMessage().contains("уже существует"), again.getMessage());
    }

    @Test(groups = {"selftest"}, description = "migrate с неверным ключом — ошибка с именами ключей, файл не создаётся")
    public void migrateWithWrongKeyWritesNothing() throws Exception {
        Path dir = Files.createTempDirectory("migrate");
        Path file = dir.resolve("test.properties");
        String secretValue = new EncryptionSettings(KEY).encryptString("db-secret");
        Files.writeString(file, "db.password=" + secretValue + "\n");
        IllegalStateException e = expectThrows(IllegalStateException.class, () -> SecretTool.migrate(file, "otherkey"));
        assertTrue(e.getMessage().contains("[db.password]"), e.getMessage());
        assertFalse(e.getMessage().contains(secretValue), e.getMessage());
        assertFalse(Files.exists(dir.resolve("test.properties.migrated")));
    }
}
