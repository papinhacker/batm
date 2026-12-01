package ru.vtb.selftest.runner;

import org.testng.annotations.Test;
import org.testng.xml.XmlSuite;
import ru.vtb.core.common.Groups;
import ru.vtb.core.common.test_runners.TestCatalog;
import ru.vtb.core.common.test_runners.TestCatalog.TestMethod;
import ru.vtb.core.common.test_runners.TestSelection;
import ru.vtb.core.common.test_runners.TestsRunner;

import java.util.*;

import static org.testng.Assert.*;

/**
 * Выбор тестов (бывший suite-generator) на фикстурах ru.vtb.selftest.runner.fixtures. Лог деплоя — синтетический:
 * строки построены по регулярке App.getDeployedServicesNames, реального образца нет.
 */
public class TestSelectionTest {

    private static final String FIXTURES = "ru.vtb.selftest.runner.fixtures";
    private static final TestCatalog CATALOG = TestCatalog.scan(FIXTURES, TestSelectionTest.class.getClassLoader());

    private static List<String> links(XmlSuite suite) {
        List<String> ids = new ArrayList<>();
        suite.getTests().forEach(t -> t.getXmlClasses().forEach(c -> c.getIncludedMethods()
                .forEach(m -> ids.add(c.getName().substring(FIXTURES.length() + 1) + "#" + m.getName()))));
        return ids;
    }

    @Test(groups = {"selftest"}, description = "Каталог: тесты пакета и подпакетов, архив помечен, группы и @TmsLink прочитаны")
    public void catalog() {
        Map<String, TestMethod> byId = new TreeMap<>();
        CATALOG.methods().forEach(m -> byId.put(m.id().substring(FIXTURES.length() + 1), m));
        assertEquals(byId.keySet(), Set.of("ParallelFixture#first", "ParallelFixture#second", "ParallelFixture#otherService",
                "ParallelFixture#twoLinks", "SerialFixture#serial", "archive.ArchivedFixture#archived"));
        assertTrue(byId.get("archive.ArchivedFixture#archived").archived());
        assertFalse(byId.get("SerialFixture#serial").archived());
        assertEquals(byId.get("ParallelFixture#twoLinks").tmsLinks(), List.of("FX-5", "FX-6"));
        assertEquals(byId.get("SerialFixture#serial").groups(), Set.of(Groups.BATM_ACC, Groups.SERIAL));
    }

    @Test(groups = {"selftest"}, description = "Лог деплоя: имена из строк 'Application <имя> is ready and available', без common")
    public void deployLogServices() {
        List<String> log = List.of(
                "2026-11-30 10:00:01 INFO  [deploy] Application batm-acc is ready and available",
                "2026-11-30 10:00:02 INFO  Application common is ready and available",
                "Application batm-bin is ready and available after 35s",
                "Application batm-dp is starting",
                "random line about Application batm-clearing",
                "Application batm-acc is ready and available",
                "Application batm-unknown-svc is ready and available");
        assertEquals(new ArrayList<>(TestSelection.deployedServices(log)), List.of("batm-acc", "batm-bin", "batm-unknown-svc"));

        List<String> warnings = new ArrayList<>();
        TestSelection selection = TestSelection.fromDeployLog(CATALOG, log, warnings::add);
        assertEquals(warnings, List.of("Нет тестов для развёрнутого сервиса 'batm-unknown-svc'"),
                "сервис без тестов — предупреждение (в App.java проверка не срабатывала)");
        List<XmlSuite> suites = selection.toSuites(4);
        assertEquals(links(suites.get(0)), List.of("ParallelFixture#first", "ParallelFixture#second",
                "ParallelFixture#otherService", "ParallelFixture#twoLinks"));
        assertEquals(links(suites.get(1)), List.of("SerialFixture#serial"));
    }

    @Test(groups = {"selftest"}, description = "Лог деплоя без сервисов с тестами — ошибка 'не выбрано ни одного теста'")
    public void deployLogWithoutTests() {
        IllegalArgumentException e = expectThrows(IllegalArgumentException.class, () -> TestSelection.fromDeployLog(CATALOG,
                List.of("Application common is ready and available"), w -> { }));
        assertTrue(e.getMessage().startsWith("Не выбрано ни одного теста"), e.getMessage());
    }

    @Test(groups = {"selftest"}, description = "По сервисам: порядок обычные -> serial, архив не выбирается, неизвестные — ошибка")
    public void byServices() {
        List<XmlSuite> suites = TestSelection.fromServices(CATALOG, " batm-acc , batm-acc ").toSuites(3);
        assertEquals(suites.size(), 2);
        assertEquals(suites.get(0).getParallel(), XmlSuite.ParallelMode.METHODS);
        assertEquals(suites.get(0).getThreadCount(), 3);
        assertEquals(links(suites.get(0)), List.of("ParallelFixture#first", "ParallelFixture#second"));
        assertEquals(suites.get(1).getParallel(), XmlSuite.ParallelMode.NONE);
        assertEquals(links(suites.get(1)), List.of("SerialFixture#serial"));
        assertTrue(suites.get(0).toXml().contains("parallel=\"methods\""), suites.get(0).toXml());
        assertEquals(suites.get(0).getParameter(TestSelection.GENERATED_PARAMETER), "true");

        assertEquals(TestSelection.fromServices(CATALOG, "batm-bin").toSuites(1).size(), 1, "без serial — один сьют");

        IllegalArgumentException e = expectThrows(IllegalArgumentException.class,
                () -> TestSelection.fromServices(CATALOG, "batm-acc,batm-nope,solar"));
        assertTrue(e.getMessage().startsWith("Неизвестные сервисы [batm-nope, solar]"), e.getMessage());
    }

    @Test(groups = {"selftest"}, description = "По BATM-id: serial из -Dtests — в последовательный сьют; метод с двумя id — один раз")
    public void byTmsLinks() {
        List<XmlSuite> suites = TestSelection.fromTmsLinks(CATALOG, "FX-4,FX-1,FX-5,FX-6").toSuites(2);
        assertEquals(links(suites.get(0)), List.of("ParallelFixture#first", "ParallelFixture#twoLinks"));
        assertEquals(links(suites.get(1)), List.of("SerialFixture#serial"), "serial-тест из -Dtests идёт в последовательный сьют");
    }

    @Test(groups = {"selftest"}, description = "Неизвестный BATM-id — ошибка со списком; id архивного теста — 'тест в архиве'")
    public void unknownAndArchivedTmsLinks() {
        IllegalArgumentException unknown = expectThrows(IllegalArgumentException.class,
                () -> TestSelection.fromTmsLinks(CATALOG, "FX-1,FX-404,FX-405"));
        assertTrue(unknown.getMessage().contains("неизвестные BATM-id [FX-404, FX-405]"), unknown.getMessage());

        IllegalArgumentException archived = expectThrows(IllegalArgumentException.class,
                () -> TestSelection.fromTmsLinks(CATALOG, "FX-1,FX-9"));
        assertTrue(archived.getMessage().contains("тест в архиве: [FX-9 ([" + FIXTURES + ".archive.ArchivedFixture#archived])]"),
                archived.getMessage());
    }

    @Test(groups = {"selftest"}, description = "Режимы TestsRunner взаимоисключающие; без режима — ошибка с подсказкой")
    public void runnerModes() {
        Map<String, String> saved = new HashMap<>();
        for (String key : List.of("depLog", "services", "tests")) {
            saved.put(key, System.getProperty(key));
            System.clearProperty(key);
        }
        try {
            IllegalArgumentException none = expectThrows(IllegalArgumentException.class, () -> TestsRunner.plan(new String[0]));
            assertTrue(none.getMessage().startsWith("Не задан режим запуска."), none.getMessage());
            System.setProperty("services", "batm-acc");
            System.setProperty("tests", "BATM-242");
            IllegalArgumentException both = expectThrows(IllegalArgumentException.class, () -> TestsRunner.plan(new String[0]));
            assertTrue(both.getMessage().startsWith("Режимы взаимоисключающие, заданы: [-Dservices, -Dtests]"), both.getMessage());
            System.clearProperty("tests");
            IllegalArgumentException withXml = expectThrows(IllegalArgumentException.class,
                    () -> TestsRunner.plan(new String[]{"TestXML/API/batm_acc/BatmAcc.xml"}));
            assertTrue(withXml.getMessage().contains("[-Dservices, путь к XML]"), withXml.getMessage());
            System.clearProperty("services");
            TestsRunner.Plan xml = TestsRunner.plan(new String[]{"TestXML/API/batm_acc/BatmAcc.xml"});
            assertEquals(xml.xmlPath(), "TestXML/API/batm_acc/BatmAcc.xml");
            assertEquals(xml.suites().get(0).getName(), "batm-acc");
        } finally {
            saved.forEach((k, v) -> {
                if (v == null) System.clearProperty(k);
                else System.setProperty(k, v);
            });
        }
    }

    @Test(groups = {"selftest"}, description = "Каталог настоящих тестов ru.vtb.api.tests: 67 методов, архивных нет, у каждого сервисная группа")
    public void realCatalog() {
        TestCatalog real = TestCatalog.scan();
        assertEquals(real.methods().size(), 67);
        assertTrue(real.methods().stream().noneMatch(TestMethod::archived));
        assertTrue(real.methods().stream().allMatch(m -> m.groups().stream().anyMatch(Groups.SERVICES::contains)));
    }
}
