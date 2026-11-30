package ru.vtb.selftest.db;

import org.testng.annotations.Test;
import ru.vtb.core.db.DbSessionFactory;
import ru.vtb.core.db.SessionFactories;
import ru.vtb.core.utils.sql.Database;
import ru.vtb.selftest.db.entity.selftest_pg.NotAnEntity;

import java.util.List;

import static org.testng.Assert.*;

/**
 * SessionFactories без БД: пакеты, отсутствие entity, флаг db.validate.
 */
public class SessionFactoriesTest {

    @Test(groups = {"selftest"}, description = "Пакет entity БД — константа Database в нижнем регистре")
    public void entityPackageName() {
        assertEquals(SessionFactories.entityPackage(Database.BATM_BIN), "ru.vtb.core.db.entity.batm_bin");
        assertEquals(SessionFactories.entityPackage(Database.BATM_TRANSACTIONS_AGR_SRV),
                "ru.vtb.core.db.entity.batm_transactions_agr_srv");
    }

    @Test(groups = {"selftest"}, description = "Entity реальных таблиц в репозитории нет: фабрики не создаются, обращение — понятная ошибка")
    public void noEntitiesNoFactory() {
        for (Database database : Database.values()) {
            assertFalse(SessionFactories.hasEntities(database), database.name());
        }
        IllegalStateException e = expectThrows(IllegalStateException.class, () -> SessionFactories.get(Database.BATM_OUTBOX));
        assertEquals(e.getMessage(), "Для БД 'batm_outbox' нет entity в пакете ru.vtb.core.db.entity.batm_outbox: SessionFactory не создаётся");
    }

    @Test(groups = {"selftest"}, description = "db.validate без entity — проверять нечего, к БД не обращается")
    public void validateWithoutEntitiesDoesNothing() {
        SessionFactories.validateAll();
        SessionFactories.closeAll();
    }

    @Test(groups = {"selftest"}, description = "Флаг -Ddb.validate по умолчанию выключен")
    public void validationFlag() {
        String previous = System.getProperty(SessionFactories.VALIDATE_PROPERTY);
        try {
            System.clearProperty(SessionFactories.VALIDATE_PROPERTY);
            assertFalse(SessionFactories.validationRequested());
            System.setProperty(SessionFactories.VALIDATE_PROPERTY, "true");
            assertTrue(SessionFactories.validationRequested());
            System.setProperty(SessionFactories.VALIDATE_PROPERTY, "false");
            assertFalse(SessionFactories.validationRequested());
        } finally {
            if (previous == null) {
                System.clearProperty(SessionFactories.VALIDATE_PROPERTY);
            } else {
                System.setProperty(SessionFactories.VALIDATE_PROPERTY, previous);
            }
        }
    }

    @Test(groups = {"selftest"}, description = "Нет ни одного @Entity — SessionFactory не создаётся (до обращения к БД)")
    public void buildWithoutEntityFails() {
        IllegalStateException e = expectThrows(IllegalStateException.class,
                () -> DbSessionFactory.build("selftest_db", null, List.of(NotAnEntity.class)));
        assertTrue(e.getMessage().contains("нет ни одного @Entity"), e.getMessage());
    }
}
