package ru.vtb.selftest.runner;

import org.testng.annotations.Test;
import org.testng.xml.Parser;
import org.testng.xml.XmlSuite;
import ru.vtb.core.common.Groups;
import ru.vtb.core.common.test_runners.TestCatalog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.testng.Assert.*;

/**
 * Выбор по группам против TestXML: для каждого сервиса набор методов из сьютов с этим name совпадает с набором
 * методов с этой группой, а методы сьютов parallel="none" — с группой serial.
 * <p>
 * Известные расхождения перечислены явно и в TestXML/коде НЕ исправлены (решает пользователь): тест падает и на
 * новом расхождении, и если известное исчезло (тогда убрать его из списка).
 */
public class TestXmlComparisonTest {

    private static final Pattern SUITE_PARALLEL_NONE = Pattern.compile("<suite\\b[^>]*\\bparallel\\s*=\\s*\"none\"");

    /** Расхождения на 01.12.2026 */
    static final List<String> KNOWN_DISCREPANCIES = List.of(
            "batm-dp: только в TestXML: ru.vtb.api.tests.batm_dp.BatmDpTests#testBATM298",
            "batm-dp: только в TestXML: ru.vtb.api.tests.batm_dp.BatmDpTests#testBATM299",
            "batm-dp: только в TestXML: ru.vtb.api.tests.batm_dp.BatmDpTests#testBATM300",
            "batm-dp: только в TestXML: ru.vtb.api.tests.batm_dp.BatmDpTests#testBATM301",
            "batm-dp: только в TestXML: ru.vtb.api.tests.batm_dp.BatmDpTests#testBATM302",
            "batm-dp: только в TestXML: ru.vtb.api.tests.batm_dp.BatmDpTests#testBATM400",
            "batm-zod: только в группах: ru.vtb.api.tests.batm_zod.BatmZodTests#testBATM257",
            "batm-zod: только в группах: ru.vtb.api.tests.batm_zod.BatmZodTests#testBATM351",
            "сьют не сервис (нет в Groups.SERVICES): not-tests",
            // тесты меняют общее состояние стенда (бизнес-дата, запуск выгрузки) — serial; в TestXML их нет
            "serial: только в группах: ru.vtb.api.tests.batm_zod.BatmZodTests#testBATM257",
            "serial: только в группах: ru.vtb.api.tests.batm_zod.BatmZodTests#testBATM351");

    @Test(groups = {"selftest"}, description = "Для каждого сервиса набор методов по группе совпадает с TestXML (кроме известных расхождений)")
    public void groupsMatchTestXml() throws IOException {
        Map<String, Set<String>> xmlByService = new TreeMap<>();
        Set<String> xmlSerial = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("TestXML"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".xml")).sorted().toList()) {
                // явный parallel="none" у <suite> (Parser без атрибута тоже отдаёт NONE)
                boolean explicitNone = SUITE_PARALLEL_NONE.matcher(Files.readString(file)).find();
                for (XmlSuite suite : new Parser(file.toString()).parseToList()) {
                    Set<String> methods = xmlByService.computeIfAbsent(suite.getName(), s -> new TreeSet<>());
                    suite.getTests().forEach(t -> t.getXmlClasses().forEach(c -> c.getIncludedMethods()
                            .forEach(m -> {
                                methods.add(c.getName() + "#" + m.getName());
                                if (explicitNone) {
                                    xmlSerial.add(c.getName() + "#" + m.getName());
                                }
                            })));
                }
            }
        }
        TestCatalog catalog = TestCatalog.scan();
        List<String> discrepancies = new ArrayList<>();
        for (String suite : xmlByService.keySet()) {
            if (!Groups.SERVICES.contains(suite)) {
                discrepancies.add("сьют не сервис (нет в Groups.SERVICES): " + suite);
            }
        }
        for (String service : Groups.SERVICES) {
            Set<String> xml = xmlByService.getOrDefault(service, Set.of());
            Set<String> grouped = new TreeSet<>();
            catalog.methods().stream().filter(m -> !m.archived() && m.groups().contains(service)).forEach(m -> grouped.add(m.id()));
            xml.stream().filter(m -> !grouped.contains(m)).forEach(m -> discrepancies.add(service + ": только в TestXML: " + m));
            grouped.stream().filter(m -> !xml.contains(m)).forEach(m -> discrepancies.add(service + ": только в группах: " + m));
        }
        Set<String> serial = new TreeSet<>();
        catalog.methods().stream().filter(m -> !m.archived() && m.groups().contains(Groups.SERIAL)).forEach(m -> serial.add(m.id()));
        xmlSerial.stream().filter(m -> !serial.contains(m)).forEach(m -> discrepancies.add("serial: только в TestXML (parallel=none): " + m));
        serial.stream().filter(m -> !xmlSerial.contains(m)).forEach(m -> discrepancies.add("serial: только в группах: " + m));

        List<String> unexpected = discrepancies.stream().filter(d -> !KNOWN_DISCREPANCIES.contains(d)).toList();
        List<String> gone = KNOWN_DISCREPANCIES.stream().filter(d -> !discrepancies.contains(d)).toList();
        assertTrue(unexpected.isEmpty() && gone.isEmpty(), ("Сравнение групп с TestXML:%nновые расхождения:%n%s%n"
                + "известные, которых больше нет (убрать из KNOWN_DISCREPANCIES):%n%s")
                .formatted(String.join("\n", unexpected), String.join("\n", gone)));
        assertFalse(serial.isEmpty(), "serial-тесты найдены");
    }
}
