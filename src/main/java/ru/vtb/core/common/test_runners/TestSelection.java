package ru.vtb.core.common.test_runners;

import org.testng.xml.*;
import ru.vtb.core.common.Groups;
import ru.vtb.core.common.Log;
import ru.vtb.core.common.test_runners.TestCatalog.TestMethod;

import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Выбор тестов для запуска (бывший suite-generator) и построение сьютов TestNG.
 * <ul>
 *     <li>по логу деплоя — сервисы из строк «Application &lt;имя&gt; is ready and available», кроме «common»
 *     (регулярка из suite-generator App.getDeployedServicesNames); сервис без тестов — предупреждение;</li>
 *     <li>по списку сервисов (= групп {@link Groups#SERVICES}); неизвестный сервис — ошибка;</li>
 *     <li>по BATM-id ({@code @TmsLink}); неизвестный id — ошибка, id архивного теста — ошибка «тест в архиве».</li>
 * </ul>
 * Архивные тесты не выбираются. Сьюты: сначала параллельный (без группы serial), затем последовательный (serial).
 */
public final class TestSelection {

    /** Параметр сгенерированных сьютов: TestNGListener не переопределяет для них parallel */
    public static final String GENERATED_PARAMETER = "batm.generated";
    static final String READY_MARKER = "is ready and available";
    private static final Pattern DEPLOYED_SERVICE = Pattern.compile("(?<=Application ).*?(?= is ready and available)");
    private static final String NOT_A_SERVICE = "common";

    private final String description;
    private final List<TestMethod> selected;

    private TestSelection(String description, List<TestMethod> selected) {
        if (selected.isEmpty()) {
            throw new IllegalArgumentException("Не выбрано ни одного теста (" + description + ")");
        }
        this.description = description;
        this.selected = List.copyOf(selected);
    }

    /**
     * @return сервисы, развёрнутые по логу деплоя (в порядке появления, без «common»)
     */
    public static Set<String> deployedServices(List<String> deployLogLines) {
        Set<String> services = new LinkedHashSet<>();
        for (String line : deployLogLines) {
            if (!line.contains(READY_MARKER)) {
                continue;
            }
            Matcher matcher = DEPLOYED_SERVICE.matcher(line);
            if (matcher.find()) {
                services.add(matcher.group());
            }
        }
        services.remove(NOT_A_SERVICE);
        return services;
    }

    /**
     * Тесты развёрнутых сервисов. Сервис без тестов — предупреждение (warnings), не ошибка.
     */
    public static TestSelection fromDeployLog(TestCatalog catalog, List<String> deployLogLines, Consumer<String> warnings) {
        Set<String> services = deployedServices(deployLogLines);
        Log.info("Сервисы из лога деплоя: " + services);
        List<TestMethod> selected = new ArrayList<>();
        for (String service : services) {
            List<TestMethod> tests = activeWithGroup(catalog, service);
            if (tests.isEmpty()) {
                warnings.accept("Нет тестов для развёрнутого сервиса '%s'".formatted(service));
            }
            addAll(selected, tests);
        }
        return new TestSelection("сервисы из лога деплоя " + services, selected);
    }

    public static TestSelection fromDeployLog(TestCatalog catalog, List<String> deployLogLines) {
        return fromDeployLog(catalog, deployLogLines, Log::warning);
    }

    /**
     * @param servicesCsv сервисы (группы) через запятую
     */
    public static TestSelection fromServices(TestCatalog catalog, String servicesCsv) {
        List<String> services = splitCsv(servicesCsv);
        List<String> unknown = services.stream().filter(s -> !Groups.SERVICES.contains(s)).toList();
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Неизвестные сервисы %s. Известные: %s".formatted(unknown, Groups.SERVICES));
        }
        List<TestMethod> selected = new ArrayList<>();
        services.forEach(service -> addAll(selected, activeWithGroup(catalog, service)));
        return new TestSelection("сервисы " + services, selected);
    }

    /**
     * @param tmsLinksCsv BATM-id через запятую
     */
    public static TestSelection fromTmsLinks(TestCatalog catalog, String tmsLinksCsv) {
        List<String> ids = splitCsv(tmsLinksCsv);
        List<String> unknown = new ArrayList<>();
        List<String> archived = new ArrayList<>();
        List<TestMethod> selected = new ArrayList<>();
        for (String id : ids) {
            List<TestMethod> withLink = catalog.methods().stream().filter(m -> m.tmsLinks().contains(id)).toList();
            List<TestMethod> active = withLink.stream().filter(m -> !m.archived()).toList();
            if (withLink.isEmpty()) {
                unknown.add(id);
            } else if (active.isEmpty()) {
                archived.add("%s (%s)".formatted(id, withLink.stream().map(TestMethod::id).toList()));
            } else {
                addAll(selected, active);
            }
        }
        List<String> errors = new ArrayList<>();
        if (!unknown.isEmpty()) {
            errors.add("неизвестные BATM-id " + unknown);
        }
        if (!archived.isEmpty()) {
            errors.add("тест в архиве: " + archived);
        }
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException("Не удалось выбрать тесты: " + String.join("; ", errors));
        }
        return new TestSelection("тесты " + ids, selected);
    }

    private static List<TestMethod> activeWithGroup(TestCatalog catalog, String group) {
        return catalog.methods().stream().filter(m -> !m.archived() && m.groups().contains(group)).toList();
    }

    private static void addAll(List<TestMethod> target, List<TestMethod> methods) {
        methods.stream().filter(m -> !target.contains(m)).forEach(target::add);
    }

    private static List<String> splitCsv(String csv) {
        List<String> values = new ArrayList<>();
        for (String part : csv == null ? new String[0] : csv.split(",")) {
            String value = part.trim();
            if (!value.isEmpty() && !values.contains(value)) {
                values.add(value);
            }
        }
        if (values.isEmpty()) {
            throw new IllegalArgumentException("Пустой список: '%s'".formatted(csv));
        }
        return values;
    }

    public List<TestMethod> selected() {
        return selected;
    }

    public String description() {
        return description;
    }

    /**
     * @return параллельный сьют (тесты без serial, parallel=methods) и затем последовательный (serial);
     * пустой сьют не создаётся
     */
    public List<XmlSuite> toSuites(int threadCount) {
        List<TestMethod> parallel = selected.stream().filter(m -> !m.groups().contains(Groups.SERIAL)).toList();
        List<TestMethod> serial = selected.stream().filter(m -> m.groups().contains(Groups.SERIAL)).toList();
        List<XmlSuite> suites = new ArrayList<>();
        if (!parallel.isEmpty()) {
            suites.add(suite("batm-parallel", parallel, XmlSuite.ParallelMode.METHODS, Math.max(1, threadCount)));
        }
        if (!serial.isEmpty()) {
            suites.add(suite("batm-serial", serial, XmlSuite.ParallelMode.NONE, 1));
        }
        return suites;
    }

    private XmlSuite suite(String name, List<TestMethod> methods, XmlSuite.ParallelMode parallel, int threadCount) {
        XmlSuite suite = new XmlSuite();
        suite.setName(name);
        suite.setParallel(parallel);
        suite.setThreadCount(threadCount);
        suite.setParameters(new LinkedHashMap<>(Map.of(GENERATED_PARAMETER, "true", "batm.selection", description)));
        XmlTest test = new XmlTest(suite);
        test.setName(name + "-tests");
        Map<String, List<XmlInclude>> byClass = new LinkedHashMap<>();
        for (TestMethod method : methods) {
            byClass.computeIfAbsent(method.className(), c -> new ArrayList<>()).add(new XmlInclude(method.methodName()));
        }
        List<XmlClass> classes = new ArrayList<>();
        byClass.forEach((className, includes) -> {
            XmlClass xmlClass = new XmlClass(className, false);
            xmlClass.setIncludedMethods(includes);
            classes.add(xmlClass);
        });
        test.setXmlClasses(classes);
        return suite;
    }
}
