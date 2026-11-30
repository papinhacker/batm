package ru.vtb.selftest.db;

import jakarta.persistence.Entity;
import org.testng.annotations.Test;
import ru.vtb.core.db.EntityScanner;
import ru.vtb.selftest.db.entity.selftest_pg.NotAnEntity;
import ru.vtb.selftest.db.entity.selftest_pg.SelftestRecord;
import ru.vtb.selftest.db.entity.selftest_pg.audit.SelftestAudit;
import ru.vtb.selftest.db.entity.selftest_pg.audit.SelftestAuditId;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import static org.testng.Assert.*;

/**
 * Поиск entity по пакету: каталог классов (mvn test, IDE) и jar (fat-jar) — с записями каталогов и без них.
 */
public class EntityScannerTest {

    private static final String GENERATED_PACKAGE = "ru.vtb.selftest.db.generated";

    @Test(groups = {"selftest"}, description = "Каталог классов: @Entity и @Embeddable пакета и подпакетов, без прочих классов")
    public void scansDirectoryWithSubpackages() {
        List<Class<?>> classes = EntityScanner.scan("ru.vtb.selftest.db.entity.selftest_pg");
        assertEquals(classes, List.of(SelftestRecord.class, SelftestAudit.class, SelftestAuditId.class));
        assertFalse(classes.contains(NotAnEntity.class));
    }

    @Test(groups = {"selftest"}, description = "Нет пакета — пустой список, не ошибка")
    public void missingPackageIsEmpty() {
        assertEquals(EntityScanner.scan("ru.vtb.selftest.db.entity.no_such_db"), List.of());
    }

    @Test(groups = {"selftest"}, description = "Jar с записями каталогов (как fat-jar из assembly)")
    public void scansJarWithDirectoryEntries() throws Exception {
        assertFindsGeneratedEntity(true);
    }

    @Test(groups = {"selftest"}, description = "Jar без записей каталогов — поиск по jar-файлам classpath")
    public void scansJarWithoutDirectoryEntries() throws Exception {
        assertFindsGeneratedEntity(false);
    }

    private void assertFindsGeneratedEntity(boolean directoryEntries) throws Exception {
        Path jar = buildJar(directoryEntries);
        try (URLClassLoader loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, getClass().getClassLoader())) {
            List<Class<?>> classes = EntityScanner.scan(GENERATED_PACKAGE, loader);
            assertEquals(classes.stream().map(Class::getName).toList(),
                    List.of(GENERATED_PACKAGE + ".GeneratedEntity", GENERATED_PACKAGE + ".sub.GeneratedSubEntity"));
            assertTrue(classes.get(0).isAnnotationPresent(Entity.class));
        }
    }

    /**
     * Компилирует две entity в пакет, которого нет в test-classes, и складывает их в jar.
     */
    private static Path buildJar(boolean directoryEntries) throws IOException {
        Path work = Files.createTempDirectory("entity-scanner");
        Path sources = work.resolve("src");
        Path classes = work.resolve("classes");
        Files.createDirectories(classes);
        Path entity = writeSource(sources, GENERATED_PACKAGE, "GeneratedEntity");
        Path subEntity = writeSource(sources, GENERATED_PACKAGE + ".sub", "GeneratedSubEntity");
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "нужен JDK (javac)");
        String jakarta = new File(Entity.class.getProtectionDomain().getCodeSource().getLocation().getPath()).getPath();
        int status = compiler.run(null, null, null, "-proc:none", "-classpath", jakarta, "-d", classes.toString(),
                entity.toString(), subEntity.toString());
        assertEquals(status, 0, "компиляция тестовых entity");

        Path jar = work.resolve(directoryEntries ? "with-dirs.jar" : "without-dirs.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar));
             Stream<Path> files = Files.walk(classes)) {
            for (Path file : files.sorted().toList()) {
                String name = classes.relativize(file).toString().replace(File.separatorChar, '/');
                if (name.isEmpty()) {
                    continue;
                }
                if (Files.isDirectory(file)) {
                    if (directoryEntries) {
                        out.putNextEntry(new JarEntry(name + "/"));
                        out.closeEntry();
                    }
                } else {
                    out.putNextEntry(new JarEntry(name));
                    Files.copy(file, (OutputStream) out);
                    out.closeEntry();
                }
            }
        }
        return jar;
    }

    private static Path writeSource(Path root, String packageName, String className) throws IOException {
        Path file = root.resolve(packageName.replace('.', '/')).resolve(className + ".java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                package %s;

                @jakarta.persistence.Entity
                public class %s {
                    @jakarta.persistence.Id
                    private Long id;
                }
                """.formatted(packageName, className), StandardCharsets.UTF_8);
        return file;
    }
}
