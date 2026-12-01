package ru.vtb.core.common.test_runners;

import org.testng.TestNG;
import org.testng.xml.Parser;
import org.testng.xml.XmlSuite;
import ru.vtb.core.common.listeners.TestNGListener;
import ru.vtb.core.utils.TestRunnerUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Запуск тестов из fat-jar. Режимы (взаимоисключающие):
 * <pre>
 * java -Dcenv=test -DdepLog=&lt;лог деплоя&gt;     -jar auto-testing-1.0-fat-tests.jar   тесты развёрнутых сервисов
 * java -Dcenv=test -Dservices=batm-acc,batm-bin -jar auto-testing-1.0-fat-tests.jar   тесты сервисов (= групп)
 * java -Dcenv=test -Dtests=BATM-242,BATM-283   -jar auto-testing-1.0-fat-tests.jar   тесты по @TmsLink
 * java -Dcenv=test -jar auto-testing-1.0-fat-tests.jar TestXML/API/batm_acc/BatmAcc.xml   XML (переходный период)
 * </pre>
 * Для -DdepLog/-Dservices/-Dtests строятся два сьюта в одном запуске TestNG (один отчёт Allure, один код возврата):
 * параллельный (parallel=methods, -DthreadCount) из тестов без группы serial, затем последовательный из serial.
 * Kafka и прочие общие ресурсы стартуют один раз на запуск ({@link RunLifecycle}).
 * {@code -DdryRun=true} — напечатать сьюты (XML) и выйти, ничего не запуская.
 * <p>
 * Код возврата: 0 — всё прошло; иначе битовая маска TestNG (1 — падения, 2 — пропуски, 8 — тестов не найдено);
 * {@value #EXIT_CODE_USAGE} — неверные аргументы (режим, неизвестные сервисы/BATM-id, тест в архиве, пустой выбор).
 */
public class TestsRunner {

    /**
     * Код возврата при неверных аргументах.
     */
    static final int EXIT_CODE_USAGE = 2;

    private static final String USAGE = """
            Укажите ровно один режим:
              -DdepLog=<файл лога деплоя>      тесты сервисов из строк "Application <имя> is ready and available"
              -Dservices=batm-acc,batm-bin     тесты сервисов (групп)
              -Dtests=BATM-242,BATM-283        тесты по @TmsLink
              <путь к XML-сьюту> (первый аргумент) — старый режим
            Пример: java -Dcenv=test -Dservices=batm-acc -jar auto-testing-1.0-fat-tests.jar
            -DdryRun=true — только напечатать сьюты.""";

    public static void main(String[] args) {
        Plan plan;
        try {
            plan = plan(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(EXIT_CODE_USAGE);
            return;
        }
        if (Boolean.getBoolean("dryRun")) {
            plan.suites().forEach(suite -> System.out.println(suite.toXml()));
            return;
        }
        TestRunnerUtils.unpackResources();

        TestNG testNG = new TestNG();
        if (plan.xmlPath() != null) {
            // старый режим — как раньше: TestNG сам читает XML
            testNG.setTestSuites(List.of(plan.xmlPath()));
        } else {
            testNG.setXmlSuites(plan.suites());
        }
        RunLifecycle.run(testNG, RunLifecycle.Hooks.DEFAULT);
        // System.exit нужен для кода возврата: при обычном выходе из main JVM всегда завершается с кодом 0.
        // getStatus(): 0 — всё прошло; иначе битовая маска TestNG (1 — падения, 2 — пропуски, 8 — тестов не найдено).
        System.exit(testNG.getStatus());
    }

    /**
     * Что запускать: построенные сьюты или (старый режим) путь к XML и его разобранные сьюты (для dryRun).
     */
    public record Plan(List<XmlSuite> suites, String xmlPath) {
    }

    /**
     * @return план запуска по режиму из -D свойств и аргументов
     * @throws IllegalArgumentException не задан режим, задано несколько, или выбор тестов невозможен
     */
    public static Plan plan(String[] args) {
        String depLog = property("depLog");
        String services = property("services");
        String tests = property("tests");
        String xml = args.length > 0 && args[0] != null && !args[0].isBlank() ? args[0] : null;

        List<String> modes = new ArrayList<>();
        if (depLog != null) modes.add("-DdepLog");
        if (services != null) modes.add("-Dservices");
        if (tests != null) modes.add("-Dtests");
        if (xml != null) modes.add("путь к XML");
        if (modes.size() != 1) {
            throw new IllegalArgumentException((modes.isEmpty() ? "Не задан режим запуска." : "Режимы взаимоисключающие, заданы: " + modes + ".")
                    + "\n" + USAGE);
        }
        if (xml != null) {
            return new Plan(parseXml(xml), xml);
        }
        TestCatalog catalog = TestCatalog.scan();
        TestSelection selection;
        if (depLog != null) {
            selection = TestSelection.fromDeployLog(catalog, readLines(depLog));
        } else if (services != null) {
            selection = TestSelection.fromServices(catalog, services);
        } else {
            selection = TestSelection.fromTmsLinks(catalog, tests);
        }
        return new Plan(selection.toSuites(TestNGListener.parseThreadCount(System.getProperty("threadCount"))), null);
    }

    private static String property(String name) {
        String value = System.getProperty(name);
        return value == null || value.isBlank() ? null : value;
    }

    private static List<String> readLines(String file) {
        try {
            return Files.readAllLines(Path.of(file));
        } catch (IOException e) {
            throw new IllegalArgumentException("Не удалось прочитать лог деплоя '%s': %s".formatted(file, e.getMessage()), e);
        }
    }

    private static List<XmlSuite> parseXml(String path) {
        if (!Files.isRegularFile(Path.of(path))) {
            throw new IllegalArgumentException("XML-сьют '%s' не найден".formatted(path));
        }
        try {
            return new Parser(path).parseToList();
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось прочитать XML-сьют '%s': %s".formatted(path, e.getMessage()), e);
        }
    }
}
