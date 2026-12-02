package ru.vtb.selftest;

import io.qameta.allure.TmsLink;
import io.qameta.allure.TmsLinks;
import org.testng.annotations.Test;
import ru.vtb.core.common.Groups;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

import static org.testng.Assert.*;

/**
 * Разметка тестов: у каждого неархивного {@code @Test} из ru.vtb.api.tests есть сервисная группа
 * ({@link Groups#SERVICES}) и {@code @TmsLink}, и один @TmsLink не стоит у двух методов.
 * Классы загружаются без инициализации (статические поля тестов обращаются к стенду).
 */
public class TestAnnotationsTest {

    private static final String TESTS_PACKAGE = "ru.vtb.api.tests";
    private static final String ARCHIVE_PACKAGE = TESTS_PACKAGE + ".archive";
    /** Защита от «пустого» обхода: сейчас тестов 67 */
    private static final int MIN_EXPECTED_TESTS = 60;

    @Test(groups = {"selftest"}, description = "У каждого @Test — сервисная группа и @TmsLink, @TmsLink не повторяется")
    public void everyTestHasServiceGroupAndUniqueTmsLink() throws Exception {
        List<Method> tests = testMethods();
        assertTrue(tests.size() >= MIN_EXPECTED_TESTS, "найдено только %d @Test в %s".formatted(tests.size(), TESTS_PACKAGE));

        List<String> problems = new ArrayList<>();
        Map<String, List<String>> methodsByLink = new TreeMap<>();
        for (Method method : tests) {
            String id = method.getDeclaringClass().getName() + "#" + method.getName();
            Test test = method.getAnnotation(Test.class);
            if (Arrays.stream(test.groups()).noneMatch(Groups.SERVICES::contains)) {
                problems.add(id + ": нет сервисной группы (groups = %s)".formatted(Arrays.toString(test.groups())));
            }
            List<String> links = tmsLinks(method);
            if (links.isEmpty()) {
                problems.add(id + ": нет @TmsLink");
            }
            links.forEach(link -> methodsByLink.computeIfAbsent(link, l -> new ArrayList<>()).add(id));
        }
        methodsByLink.forEach((link, methods) -> {
            if (methods.size() > 1) {
                problems.add("@TmsLink(\"%s\") у нескольких методов: %s".formatted(link, methods));
            }
        });
        assertTrue(problems.isEmpty(), "Нарушения разметки тестов (%d):%n%s".formatted(problems.size(), String.join("\n", problems)));
    }

    private static List<String> tmsLinks(Method method) {
        List<String> links = new ArrayList<>();
        TmsLink single = method.getAnnotation(TmsLink.class);
        if (single != null) {
            links.add(single.value());
        }
        TmsLinks multiple = method.getAnnotation(TmsLinks.class);
        if (multiple != null) {
            Arrays.stream(multiple.value()).map(TmsLink::value).forEach(links::add);
        }
        return links;
    }

    /**
     * @return методы с @Test, объявленные в классах ru.vtb.api.tests (кроме archive)
     */
    private static List<Method> testMethods() throws IOException, URISyntaxException, ClassNotFoundException {
        ClassLoader loader = TestAnnotationsTest.class.getClassLoader();
        String path = TESTS_PACKAGE.replace('.', '/');
        List<Method> result = new ArrayList<>();
        Enumeration<URL> roots = loader.getResources(path);
        assertTrue(roots.hasMoreElements(), "каталог классов " + path + " не найден");
        while (roots.hasMoreElements()) {
            URL url = roots.nextElement();
            assertEquals(url.getProtocol(), "file", "ожидается каталог test-classes: " + url);
            Path root = Path.of(url.toURI());
            List<Path> classFiles;
            try (Stream<Path> files = Files.walk(root)) {
                classFiles = files.filter(p -> p.toString().endsWith(".class")).sorted().toList();
            }
            for (Path file : classFiles) {
                String relative = root.relativize(file).toString().replace(java.io.File.separatorChar, '.');
                String className = TESTS_PACKAGE + "." + relative.substring(0, relative.length() - ".class".length());
                if (className.startsWith(ARCHIVE_PACKAGE + ".")) {
                    continue;
                }
                Class<?> type = Class.forName(className, false, loader);
                for (Method method : type.getDeclaredMethods()) {
                    if (method.isAnnotationPresent(Test.class)) {
                        result.add(method);
                    }
                }
            }
        }
        return result;
    }
}
