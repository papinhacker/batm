package ru.vtb.tools;

import ru.vtb.core.common.Enc2Cipher;
import ru.vtb.core.common.EncryptionSettings;
import ru.vtb.core.common.SecretException;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Секреты для properties (тот же формат и ключ, что у ru.vtb.core.common.Secrets).
 * <pre>
 * java -Dekey=&lt;ключ&gt; -cp auto-testing-1.0-fat-tests.jar ru.vtb.tools.SecretTool encrypt &lt;строка&gt;   → ENC2:…
 * java -Dekey=&lt;ключ&gt; -cp auto-testing-1.0-fat-tests.jar ru.vtb.tools.SecretTool decrypt &lt;строка&gt;   (ENC2 или старый DES)
 * java -Dekey=&lt;ключ&gt; -cp auto-testing-1.0-fat-tests.jar ru.vtb.tools.SecretTool migrate &lt;файл.properties&gt;
 * </pre>
 * migrate перешифровывает старые DES-значения секретов в ENC2 и пишет {@code <файл>.migrated} рядом
 * (исходный файл не меняется; существующий .migrated не перезаписывается). Секретами считаются ключи, в имени
 * которых есть password, secret или access.key. В stdout — только имена ключей, без значений.
 * <p>
 * Ключ — из -Dekey. EnvConstants не используется, поэтому -Dcenv не нужен. При ошибке — исключение с понятным
 * текстом (код возврата JVM — 1).
 */
public final class SecretTool {

    public static final String KEY_PROPERTY = "ekey";
    public static final String MIGRATED_SUFFIX = ".migrated";
    private static final String USAGE = "Использование: java -D" + KEY_PROPERTY
            + "=<ключ> -cp <fat-jar> ru.vtb.tools.SecretTool encrypt|decrypt <строка> | migrate <файл.properties>";

    /** Имена ключей, значения которых — секреты */
    static final Pattern SECRET_KEY_NAME = Pattern.compile("(?i).*(password|secret|access\\.key).*");
    /** Ключ и значение строки properties: ключ до первого '=', ':' или пробела; разделитель с пробелами вокруг */
    private static final Pattern KEY_VALUE = Pattern.compile("^(\\s*)((?:\\\\.|[^=:\\s\\\\])+)(\\s*[=:]?\\s*)(.*)$");
    private static final Pattern LINE = Pattern.compile("[^\\n]*\\n|[^\\n]+$");

    private SecretTool() {
    }

    public static void main(String[] args) {
        if (args.length != 2) {
            throw new IllegalArgumentException("Ожидается 2 аргумента, передано %d. %s".formatted(args.length, USAGE));
        }
        System.out.println(run(args[0], args[1], System.getProperty(KEY_PROPERTY)));
    }

    /**
     * @param command  encrypt, decrypt или migrate
     * @param argument строка для шифрования / зашифрованная строка / путь к файлу properties
     * @param key      ключ шифрования (значение -Dekey)
     * @return результат (для migrate — отчёт с именами ключей)
     */
    public static String run(String command, String argument, String key) {
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Не задан ключ шифрования: передайте -D%s=<ключ>. %s".formatted(KEY_PROPERTY, USAGE));
        }
        if (argument == null || argument.isEmpty()) {
            throw new IllegalArgumentException("Не задан аргумент команды. " + USAGE);
        }
        return switch (command) {
            case "encrypt" -> Enc2Cipher.encrypt(argument, key);
            case "decrypt" -> decrypt(argument, key);
            case "migrate" -> migrate(Path.of(argument), key).report();
            default -> throw new IllegalArgumentException("Неизвестная команда '%s'. %s".formatted(command, USAGE));
        };
    }

    /**
     * @return расшифрованное значение ENC2 или старого DES
     */
    public static String decrypt(String value, String key) {
        return Enc2Cipher.isEnc2(value) ? Enc2Cipher.decrypt(value, key) : new EncryptionSettings(key).decryptString(value);
    }

    /* ---------------------------------------------- migrate ---------------------------------------------- */

    /**
     * Итог перешифровки (только имена ключей).
     */
    public record Migration(Path target, List<String> migrated, List<String> alreadyEnc2, List<String> suspicious) {

        public String report() {
            StringBuilder report = new StringBuilder();
            report.append("Перешифровано в ENC2 (%d): %s%n".formatted(migrated.size(), migrated));
            report.append("Уже в ENC2 (%d): %s%n".formatted(alreadyEnc2.size(), alreadyEnc2));
            if (!suspicious.isEmpty()) {
                report.append("Похоже на DES, но имя ключа не похоже на секрет — не тронуто, проверьте (%d): %s%n"
                        .formatted(suspicious.size(), suspicious));
            }
            report.append("Записан файл: ").append(target);
            return report.toString();
        }
    }

    /**
     * Перешифровывает старые DES-значения секретов файла в ENC2 и пишет {@code <файл>.migrated}.
     * Комментарии, порядок, пробелы и переводы строк сохраняются; меняется только значение секрета.
     *
     * @throws IllegalStateException .migrated уже есть, значение секрета не расшифровано (файл не пишется)
     *                               или итоговая проверка не прошла
     */
    public static Migration migrate(Path file, String key) {
        Path target = file.resolveSibling(file.getFileName() + MIGRATED_SUFFIX);
        if (Files.exists(target)) {
            throw new IllegalStateException("Файл '%s' уже существует: удалите или переименуйте его и запустите migrate снова"
                    .formatted(target));
        }
        String original;
        try {
            // ISO-8859-1 — байт в символ: строки, которые не меняются, записываются байт в байт
            original = Files.readString(file, StandardCharsets.ISO_8859_1);
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось прочитать '%s': %s".formatted(file, e.getMessage()), e);
        }
        EncryptionSettings des = new EncryptionSettings(key);
        List<String> migrated = new ArrayList<>();
        List<String> alreadyEnc2 = new ArrayList<>();
        List<String> suspicious = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        StringBuilder result = new StringBuilder();
        boolean continuation = false;

        Matcher lines = LINE.matcher(original);
        while (lines.find()) {
            String line = lines.group();
            String ending = line.endsWith("\r\n") ? "\r\n" : line.endsWith("\n") ? "\n" : "";
            String body = line.substring(0, line.length() - ending.length());
            boolean continued = continuation;
            continuation = endsWithContinuation(body);
            String trimmed = body.stripLeading();
            Matcher keyValue = KEY_VALUE.matcher(body);
            if (continued || trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!") || !keyValue.matches()) {
                result.append(line);
                continue;
            }
            String name = keyValue.group(2);
            String value = keyValue.group(4);
            boolean secretName = SECRET_KEY_NAME.matcher(name).matches();
            if (!secretName) {
                if (looksLikeDes(des, value)) {
                    suspicious.add(name);
                }
                result.append(line);
                continue;
            }
            if (value.isEmpty()) {
                result.append(line);
                continue;
            }
            if (Enc2Cipher.isEnc2(value)) {
                alreadyEnc2.add(name);
                result.append(line);
                continue;
            }
            if (continuation) {
                failed.add(name + " (значение перенесено на следующую строку)");
                result.append(line);
                continue;
            }
            String plain;
            try {
                plain = des.decryptString(value);
            } catch (SecretException e) {
                failed.add(name);
                result.append(line);
                continue;
            }
            String encrypted = Enc2Cipher.encrypt(plain, key);
            if (!plain.equals(Enc2Cipher.decrypt(encrypted, key))) {
                throw new IllegalStateException("Проверка ENC2 для ключа '%s' не прошла: файл не записан".formatted(name));
            }
            migrated.add(name);
            result.append(keyValue.group(1)).append(name).append(keyValue.group(3)).append(encrypted).append(ending);
        }
        if (!failed.isEmpty()) {
            throw new IllegalStateException(("Не удалось расшифровать DES-значения ключей %s (неверный -Dekey или значение "
                    + "не зашифровано): файл '%s' не записан").formatted(failed, target));
        }
        String migratedContent = result.toString();
        verify(original, migratedContent, migrated, des, key);
        try {
            Files.writeString(target, migratedContent, StandardCharsets.ISO_8859_1, StandardOpenOption.CREATE_NEW);
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось записать '%s': %s".formatted(target, e.getMessage()), e);
        }
        return new Migration(target, migrated, alreadyEnc2, suspicious);
    }

    private static boolean endsWithContinuation(String body) {
        int backslashes = 0;
        for (int i = body.length() - 1; i >= 0 && body.charAt(i) == '\\'; i--) {
            backslashes++;
        }
        return backslashes % 2 == 1;
    }

    /**
     * Значение не секретного ключа, которое расшифровывается DES в печатный текст, — вероятно, забытый секрет.
     */
    private static boolean looksLikeDes(EncryptionSettings des, String value) {
        if (value.isEmpty() || !value.matches("[A-Za-z0-9+/]+={0,2}")) {
            return false;
        }
        try {
            String plain = des.decryptString(value);
            return !plain.isEmpty() && plain.chars().allMatch(c -> c >= 0x20 && c < 0x7f);
        } catch (SecretException e) {
            return false;
        }
    }

    /**
     * Перечитывает оба варианта как Properties: те же ключи, секреты расшифровываются в то же, прочее не изменилось.
     */
    private static void verify(String original, String migratedContent, List<String> migrated, EncryptionSettings des, String key) {
        Properties before = load(original);
        Properties after = load(migratedContent);
        if (!before.stringPropertyNames().equals(after.stringPropertyNames())) {
            throw new IllegalStateException("Проверка migrate не прошла: изменился набор ключей. Файл не записан");
        }
        for (String name : before.stringPropertyNames()) {
            String old = before.getProperty(name);
            String now = after.getProperty(name);
            boolean ok = migrated.contains(name)
                    ? Enc2Cipher.isEnc2(now) && Enc2Cipher.decrypt(now, key).equals(des.decryptString(old))
                    : old.equals(now);
            if (!ok) {
                throw new IllegalStateException("Проверка migrate не прошла для ключа '%s'. Файл не записан".formatted(name));
            }
        }
    }

    private static Properties load(String content) {
        Properties properties = new Properties();
        try {
            properties.load(new StringReader(content));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return properties;
    }
}
