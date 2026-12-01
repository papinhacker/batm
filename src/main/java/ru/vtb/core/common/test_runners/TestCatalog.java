package ru.vtb.core.common.test_runners;

import io.qameta.allure.TmsLink;
import io.qameta.allure.TmsLinks;
import org.testng.annotations.Test;
import ru.vtb.core.utils.ClassPathScanner;

import java.lang.reflect.Method;
import java.util.*;

/**
 * Все методы с {@code @Test} в пакете тестов (по умолчанию {@value #TESTS_PACKAGE}) и его подпакетах.
 * Классы ищутся {@link ClassPathScanner} (каталог классов или fat-jar) и загружаются без инициализации
 * (статические поля тестов обращаются к стенду). Тесты подпакета {@code archive} помечаются как архивные.
 */
public final class TestCatalog {

    public static final String TESTS_PACKAGE = "ru.vtb.api.tests";
    public static final String ARCHIVE_SUBPACKAGE = "archive";

    /**
     * Тестовый метод.
     *
     * @param groups    группы из {@code @Test(groups)}
     * @param tmsLinks  значения {@code @TmsLink}
     * @param archived  класс в пакете archive
     */
    public record TestMethod(String className, String methodName, Set<String> groups, List<String> tmsLinks,
                             boolean archived) {

        public String id() {
            return className + "#" + methodName;
        }
    }

    private final List<TestMethod> methods;

    public TestCatalog(List<TestMethod> methods) {
        this.methods = List.copyOf(methods);
    }

    /**
     * @return каталог тестов {@value #TESTS_PACKAGE}
     */
    public static TestCatalog scan() {
        return scan(TESTS_PACKAGE, TestCatalog.class.getClassLoader());
    }

    public static TestCatalog scan(String basePackage, ClassLoader loader) {
        String archivePrefix = basePackage + "." + ARCHIVE_SUBPACKAGE + ".";
        List<TestMethod> found = new ArrayList<>();
        for (String className : ClassPathScanner.classNames(basePackage, loader)) {
            Class<?> type;
            try {
                type = Class.forName(className, false, loader);
            } catch (ClassNotFoundException | LinkageError e) {
                throw new IllegalStateException("Не удалось загрузить класс теста '%s': %s".formatted(className, e), e);
            }
            List<Method> declared = new ArrayList<>(Arrays.asList(type.getDeclaredMethods()));
            declared.sort(Comparator.comparing(Method::getName));
            for (Method method : declared) {
                Test test = method.getAnnotation(Test.class);
                if (test == null) {
                    continue;
                }
                found.add(new TestMethod(className, method.getName(), new LinkedHashSet<>(Arrays.asList(test.groups())),
                        tmsLinks(method), className.startsWith(archivePrefix)));
            }
        }
        return new TestCatalog(found);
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

    public List<TestMethod> methods() {
        return methods;
    }
}
