package ru.vtb.core.db;

import jakarta.persistence.Converter;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.MappedSuperclass;
import ru.vtb.core.utils.ClassPathScanner;

import java.lang.annotation.Annotation;
import java.util.*;

/**
 * Поиск классов маппинга (@Entity, @Embeddable, @MappedSuperclass, @Converter) в пакете и его подпакетах —
 * без Spring и без сторонних библиотек.
 * <ul>
 *     <li>каталог классов ({@code file:}) — запуск из IDE и {@code mvn test};</li>
 *     <li>jar ({@code jar:}) — fat-jar на CI;</li>
 *     <li>если загрузчик не нашёл пакет (jar без записей каталогов), просматриваются jar-файлы classpath
 *     ({@code java.class.path} и URL загрузчика).</li>
 * </ul>
 * Классы загружаются без инициализации.
 */
public final class EntityScanner {

    static final List<Class<? extends Annotation>> MAPPING_ANNOTATIONS =
            List.of(Entity.class, Embeddable.class, MappedSuperclass.class, Converter.class);

    private EntityScanner() {
    }

    /**
     * @return классы маппинга пакета и подпакетов, отсортированные по имени; пустой список, если их нет
     */
    public static List<Class<?>> scan(String basePackage) {
        return scan(basePackage, EntityScanner.class.getClassLoader());
    }

    public static List<Class<?>> scan(String basePackage, ClassLoader loader) {
        List<Class<?>> result = new ArrayList<>();
        for (String className : ClassPathScanner.classNames(basePackage, loader)) {
            Class<?> type;
            try {
                type = Class.forName(className, false, loader);
            } catch (ClassNotFoundException | LinkageError e) {
                throw new IllegalStateException("Не удалось загрузить класс '%s' из пакета entity '%s': %s"
                        .formatted(className, basePackage, e), e);
            }
            if (MAPPING_ANNOTATIONS.stream().anyMatch(type::isAnnotationPresent)) {
                result.add(type);
            }
        }
        return result;
    }
}
