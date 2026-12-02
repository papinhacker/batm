package ru.vtb.core.common;

import org.apache.commons.lang3.StringUtils;

import java.io.FileReader;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.util.Properties;

public class EnvConstants {

    /* **************************
     ****** Working fields ******
     ***************************/

    private static final String ENV = getEnvironment();

    /* common constants */
    public static final String FILE_SEPARATOR = FileSystems.getDefault().getSeparator();
    public static final String PROJECT_DIRECTORY = System.getProperty("user.dir");
    public static final String MAIN_RESOURCES_FOLDER = PROJECT_DIRECTORY + FILE_SEPARATOR
            + "src" + FILE_SEPARATOR
            + "main" + FILE_SEPARATOR
            + "resources";
    public static final String TEST_RESOURCES_FOLDER = PROJECT_DIRECTORY + FILE_SEPARATOR
            + "src" + FILE_SEPARATOR
            + "test" + FILE_SEPARATOR
            + "resources";
    public static final String TEMP_FILES_FOLDER = TEST_RESOURCES_FOLDER + FILE_SEPARATOR + "tempFiles";
    public static final String SCHEMAS_FOLDER = TEST_RESOURCES_FOLDER + FILE_SEPARATOR + "schemas";

    private static final Properties PROPERTIES = getPropsForEnv();

    /* **************************
     ******** Constants *********
     ***************************/

    public static final Long TIMEOUT = Long.parseLong(System.getProperty("timeout", "10"));

    /* base urls data */
    public static final String BASE_URI = getProperty("base.page.uri");
    public static final String BO_JSON_API_ENDPOINT = "/bo-json-api";

    /* database data */
    public static final String DB_URI = getProperty("db.uri");
    /* пароли БД читает ru.vtb.core.utils.sql.Database (ключ пароля — у каждой БД) */

    /* s3 data */
    public static final String S3_URI = getProperty("s3.uri");
    public static final String S3_PORT = getProperty("s3.port");
    /* ключи доступа S3 — секреты: getEncryptedProperty("s3.access.key") / ("s3.secret.key") в момент использования */
    public static final String S3_REGION = getProperty("s3.region");
    public static final String S3_PROTOCOL = getProperty("s3.protocol");

    /* kafka options: настройки кластеров читает ru.vtb.core.utils.kafka.KafkaClusterConfig (ключи kafka.<имя>.*) */

    /* smtp data */
    public static final String SMTP_LOGIN = getProperty("smtp.login");
    /* пароль SMTP — секрет: getEncryptedProperty("smtp.password") в момент использования */
    public static final String SMTP_HOST = getProperty("smtp.host");

    private static String getEnvironment() {
        String cEnv = System.getProperty("cenv");
        if (StringUtils.isEmpty(cEnv)) {
            throw new RuntimeException("Unable to recognize environment name");
        }
        Log.info(String.format("About to initializing '%s' environment properties", cEnv.toUpperCase()));
        return cEnv.toLowerCase();
    }

    private static Properties getPropsForEnv() {
        Properties properties;

        try (FileReader reader = new FileReader(MAIN_RESOURCES_FOLDER + FILE_SEPARATOR
                + "properties" + FILE_SEPARATOR
                + String.format("%s.properties", EnvConstants.ENV))) {
            properties = new Properties();
            properties.load(reader);
        } catch (IOException e) {
            String err = String.format("Unable to read properties file for '%s' environment", EnvConstants.ENV);
            Log.error(err);
            throw new RuntimeException(err);
        }
        return properties;
    }

    /**
     * @return имя окружения из -Dcenv (в нижнем регистре)
     */
    public static String getEnvironmentName() {
        return ENV;
    }

    public static String getProperty(String key) {
        return PROPERTIES.getProperty(key);
    }

    /**
     * Секрет по ключу properties: переменная окружения AT_&lt;КЛЮЧ&gt;, иначе расшифрованное значение
     * (ENC2 или старый DES) — см. {@link Secrets}. Нет значения — null; ошибка — {@link SecretException} с именем ключа.
     */
    public static String getEncryptedProperty(String key) {
        return secret(key, getProperty(key));
    }

    /**
     * Секрет, значение которого уже прочитано (например, из старого ключа): key — имя для переменной окружения
     * и текста ошибок.
     */
    public static String secret(String key, String rawValue) {
        return Secrets.get(key, rawValue);
    }

}
