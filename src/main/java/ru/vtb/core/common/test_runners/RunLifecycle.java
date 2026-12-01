package ru.vtb.core.common.test_runners;

import org.testng.TestNG;
import ru.vtb.core.db.SessionFactories;
import ru.vtb.core.utils.S3Service;
import ru.vtb.core.utils.kafka.KafkaRuntimeRegistry;
import ru.vtb.core.utils.sql.DataSources;

import java.util.Objects;

/**
 * Общие ресурсы прогона: чтение Kafka (и проверка маппинга -Ddb.validate) стартуют один раз до первого сьюта,
 * закрываются после последнего — сколько бы сьютов ни было в одном запуске TestNG.
 * <p>
 * Запуск через {@link TestsRunner} — «управляемый»: TestNGListener ресурсы не трогает. Без TestsRunner
 * (запуск XML из IDE) TestNGListener по-прежнему стартует и закрывает их на сьют ({@link #startResources()},
 * {@link #closeResources()}).
 */
public final class RunLifecycle {

    /** Что сделать до первого и после последнего сьюта (подменяется в офлайн-тестах). */
    public interface Hooks {
        void begin();

        void end();

        Hooks DEFAULT = new Hooks() {
            @Override
            public void begin() {
                startResources();
            }

            @Override
            public void end() {
                closeResources();
            }
        };
    }

    private static volatile boolean managed;

    private RunLifecycle() {
    }

    /**
     * @return true — идёт запуск через {@link #run}: ресурсами управляет он, а не TestNGListener
     */
    public static boolean isManaged() {
        return managed;
    }

    /**
     * begin → testNG.run() → end (end — и при ошибке begin или прогона).
     */
    public static void run(TestNG testNG, Hooks hooks) {
        Objects.requireNonNull(hooks);
        managed = true;
        try {
            try {
                hooks.begin();
                testNG.run();
            } finally {
                hooks.end();
            }
        } finally {
            managed = false;
        }
    }

    /**
     * Чтение Kafka с конца топиков (ошибка старта любого настроенного кластера роняет прогон) и, при
     * -Ddb.validate=true, проверка entity против реальной схемы.
     */
    public static void startResources() {
        KafkaRuntimeRegistry.start();
        if (SessionFactories.validationRequested()) {
            SessionFactories.validateAll();
        }
    }

    /**
     * Закрывает Kafka, SessionFactory (раньше пулов — держат на них ссылку), пулы БД и клиент S3.
     */
    public static void closeResources() {
        closeAll(KafkaRuntimeRegistry::stop, SessionFactories::closeAll, DataSources::closeAll, S3Service::closeSharedClient);
    }

    /**
     * Выполняет все действия; первая ошибка пробрасывается, остальные добавляются к ней как suppressed.
     */
    static void closeAll(Runnable... actions) {
        RuntimeException failure = null;
        for (Runnable action : actions) {
            try {
                action.run();
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
