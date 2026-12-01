package ru.vtb.core.common.listeners;

import io.qameta.allure.Allure;
import org.testng.*;
import org.testng.annotations.ITestAnnotation;
import org.testng.xml.XmlSuite;
import ru.vtb.core.common.Log;
import ru.vtb.core.common.RetryAnalyzer;
import ru.vtb.core.db.SessionFactories;
import ru.vtb.core.utils.S3Service;
import ru.vtb.core.utils.kafka.KafkaRuntimeRegistry;
import ru.vtb.core.utils.sql.DataSources;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

public class TestNGListener implements ITestListener, ISuiteListener, IInvokedMethodListener, IReporter, IAnnotationTransformer {

    protected static int threadCount;

    static {
        threadCount = parseThreadCount(System.getProperty("threadCount"));
    }

    /**
     * @param value значение свойства -DthreadCount
     * @return число потоков; 1, если свойство не задано, или (с предупреждением в лог) если значение не число
     */
    public static int parseThreadCount(String value) {
        if (value == null || value.isBlank()) {
            return 1;
        }
        String trimmed = value.trim();
        // не больше 9 цифр — Integer.parseInt не переполнится
        if (trimmed.matches("\\d{1,9}")) {
            return Integer.parseInt(trimmed);
        }
        Log.warning("Некорректное значение -DthreadCount='%s': ожидается целое число, тесты будут запущены в 1 поток"
                .formatted(value));
        return 1;
    }

    @Override
    public void onStart(ISuite suite) {
        String suiteName = suite.getName();
        Log.info("Log level is '%s'".formatted(System.getProperty("loglevel")));
        Log.info("Начинаем запуск набора тестов: " + suiteName);
        System.setProperty("suitename", suiteName);
        XmlSuite xmlSuite = suite.getXmlSuite();
        xmlSuite.setName(suiteName);
        if (threadCount > 1 && !suiteName.toLowerCase().contains("singleThread".toLowerCase())) {
            xmlSuite.setParallel(XmlSuite.ParallelMode.TESTS);
            xmlSuite.setThreadCount(threadCount);
            xmlSuite.setPreserveOrder(true);
        }
        Log.info("Тесты будут запущенны в '%s' поток(а/ов)".formatted(String.valueOf(xmlSuite.getThreadCount())));
        // Чтение Kafka с конца топиков; ошибка старта любого настроенного кластера роняет весь прогон
        KafkaRuntimeRegistry.start();
        // -Ddb.validate=true: entity всех БД против реальной схемы (только чтение); расхождения роняют прогон
        if (SessionFactories.validationRequested()) {
            SessionFactories.validateAll();
        }
    }

    @Override
    public void onFinish(ISuite suite) {
        // каждое закрытие выполняется, даже если предыдущее упало; SessionFactory держит ссылку на пул — раньше пулов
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

    @Override
    public void onTestFailure(ITestResult result) {
        Allure.addAttachment(
                "Test console log",
                "text/plain",
                String.join("\n", Reporter.getOutput(result)));
    }

    @Override
    public void transform(ITestAnnotation annotation, Class testClass, Constructor testConstructor, Method testMethod) {
        annotation.setRetryAnalyzer(RetryAnalyzer.class);
    }
}
