package ru.vtb.core.db;

import jakarta.persistence.Converter;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.MappedSuperclass;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.annotation.Annotation;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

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
        for (String className : classNames(basePackage, loader)) {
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

    /**
     * @return имена всех классов пакета и подпакетов (без package-info, module-info)
     */
    static SortedSet<String> classNames(String basePackage, ClassLoader loader) {
        String path = basePackage.replace('.', '/') + "/";
        SortedSet<String> names = new TreeSet<>();
        try {
            Enumeration<URL> resources = loader.getResources(path);
            boolean found = false;
            while (resources.hasMoreElements()) {
                found = true;
                scanResource(resources.nextElement(), path, names);
            }
            if (!found) {
                for (File jar : classPathJars(loader)) {
                    scanJar(jar, path, names);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Ошибка поиска entity в пакете '%s': %s".formatted(basePackage, e.getMessage()), e);
        }
        return names;
    }

    private static void scanResource(URL url, String path, Set<String> names) throws IOException {
        switch (url.getProtocol()) {
            case "file" -> scanDirectory(toPath(url), path, names);
            case "jar" -> {
                URLConnection connection = url.openConnection();
                connection.setUseCaches(false);
                try (JarFile jar = ((JarURLConnection) connection).getJarFile()) {
                    scanJarEntries(jar, path, names);
                }
            }
            default -> throw new IllegalStateException("Неподдерживаемый источник классов для поиска entity: " + url);
        }
    }

    private static Path toPath(URL url) {
        try {
            return Paths.get(url.toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Некорректный URL каталога классов: " + url, e);
        }
    }

    private static void scanDirectory(Path directory, String path, Set<String> names) throws IOException {
        try (Stream<Path> files = Files.walk(directory)) {
            files.filter(Files::isRegularFile).forEach(file -> {
                String relative = directory.relativize(file).toString().replace(File.separatorChar, '/');
                addClassName(path + relative, names);
            });
        }
    }

    private static void scanJar(File file, String path, Set<String> names) throws IOException {
        try (JarFile jar = new JarFile(file)) {
            scanJarEntries(jar, path, names);
        }
    }

    private static void scanJarEntries(JarFile jar, String path, Set<String> names) {
        Enumeration<JarEntry> entries = jar.entries();
        while (entries.hasMoreElements()) {
            JarEntry entry = entries.nextElement();
            if (!entry.isDirectory() && entry.getName().startsWith(path)) {
                addClassName(entry.getName(), names);
            }
        }
    }

    private static void addClassName(String resourceName, Set<String> names) {
        if (!resourceName.endsWith(".class")) {
            return;
        }
        String className = resourceName.substring(0, resourceName.length() - ".class".length()).replace('/', '.');
        if (className.endsWith("package-info") || className.endsWith("module-info")) {
            return;
        }
        names.add(className);
    }

    private static Set<File> classPathJars(ClassLoader loader) {
        Set<File> jars = new LinkedHashSet<>();
        for (ClassLoader current = loader; current != null; current = current.getParent()) {
            if (current instanceof URLClassLoader urlClassLoader) {
                for (URL url : urlClassLoader.getURLs()) {
                    if ("file".equals(url.getProtocol())) {
                        jars.add(toPath(url).toFile());
                    }
                }
            }
        }
        String classPath = System.getProperty("java.class.path", "");
        for (String entry : classPath.split(File.pathSeparator)) {
            if (!entry.isBlank()) {
                jars.add(new File(entry));
            }
        }
        jars.removeIf(file -> !file.isFile() || !file.getName().endsWith(".jar"));
        return jars;
    }
}
