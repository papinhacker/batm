package ru.vtb.core.utils.sql;

/**
 * Базы данных стенда: имя БД (часть JDBC URL), логин и ключ пароля в properties (пароль хранится зашифрованным).
 */
public enum Database {

    SOLAR("solar", "db.password"),
    SOLAR_ACC("solar_acc", "db.password"),
    BATM_DEVICES("batm_devices", "db.password"),
    BATM_CLEARING("batm_clearing", "db.password"),
    BATM_ZOD("batm_zod", "db.password"),
    BATM_BIN("batm_bin_file", "db.batm.bin.password"),
    BATM_OUTBOX("batm_outbox", "db.batm.outbox.password"),
    BATM_ACC_ROUTE_S3("batm_acc_route_s3", "db.batm.acc.route.password"),
    BATM_ACC_ROUTE_PP("batm_acc_route_pp", "db.batm.acc.route.password"),
    BATM_ACC("batm_acc", "db.batm.acc.password"),
    BATM_TRANSACTIONS_AGR("batm_transactions_agr", "db.batm.transactions.agr.password"),
    BATM_TRANSACTIONS_AGR_SRV("batm_transactions_agr_srv", "db.batm.transactions.agr.srv.password"),
    BATM_OPERATIONS_SIOR("batm_operations_sior", "db.batm.operations.sior.password"),
    // ключ с запятой — так он записан в properties
    BATM_SIOR_PRODUCT_ACC("batm_sior_product_acc", "db.batm.sior,product.acc.password");

    private static final String LOGIN_POSTFIX = "_admin";

    private final String dbName;
    private final String passwordKey;

    Database(String dbName, String passwordKey) {
        this.dbName = dbName;
        this.passwordKey = passwordKey;
    }

    public String getDbName() {
        return dbName;
    }

    public String getLogin() {
        return dbName + LOGIN_POSTFIX;
    }

    public String getPasswordKey() {
        return passwordKey;
    }

    /**
     * @param dbUri значение db.uri (например jdbc:postgresql://host:5432/) — с завершающим '/' или без
     * @return JDBC URL этой БД
     */
    public String jdbcUrl(String dbUri) {
        return jdbcUrl(dbUri, dbName);
    }

    static String jdbcUrl(String dbUri, String dbName) {
        if (dbUri == null || dbUri.isBlank()) {
            throw new IllegalStateException("Не задано свойство db.uri");
        }
        return dbUri.trim().replaceAll("/+$", "") + "/" + dbName;
    }
}
