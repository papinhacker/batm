package ru.vtb.selftest.s3;

import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import ru.vtb.core.utils.FileHelper;
import ru.vtb.core.utils.S3Service;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.testng.Assert.*;
import static ru.vtb.core.common.EnvConstants.FILE_SEPARATOR;
import static ru.vtb.core.common.EnvConstants.TEMP_FILES_FOLDER;

/**
 * S3Service без S3: фейковый S3Client в памяти (листинг постранично по 1000 ключей, как S3).
 */
public class S3ServiceTest {

    private static final String BUCKET = "selftest-bucket";

    private FakeS3Client fake;
    private S3Service s3;
    private final List<Path> createdDirectories = new ArrayList<>();

    @BeforeMethod
    public void setUp() {
        fake = new FakeS3Client(1000);
        s3 = new S3Service(fake);
    }

    @AfterMethod(alwaysRun = true)
    public void removeDownloadedFiles() throws IOException {
        for (Path directory : createdDirectories) {
            try (Stream<Path> files = Files.walk(directory)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(file);
                }
            }
        }
        createdDirectories.clear();
    }

    @Test(groups = {"selftest"}, description = "getObjectsNames читает все страницы листинга (2500 ключей — 3 страницы)")
    public void listsAllPages() {
        IntStream.range(0, 2500).forEach(i -> fake.put(BUCKET, "dir/obj-%04d".formatted(i), new byte[]{1}));
        fake.put(BUCKET, "other/x", new byte[]{1});
        List<String> names = s3.getObjectsNames(BUCKET);
        assertEquals(names.size(), 2501);
        assertEquals(new HashSet<>(names).size(), 2501);
        assertTrue(names.contains("dir/obj-2499"));
        assertEquals(fake.listCalls.get(), 3);
    }

    @Test(groups = {"selftest"}, description = "Перегрузка с prefix — только ключи с префиксом, тоже все страницы")
    public void listsByPrefix() {
        IntStream.range(0, 1500).forEach(i -> fake.put(BUCKET, "a/%04d".formatted(i), new byte[]{1}));
        IntStream.range(0, 10).forEach(i -> fake.put(BUCKET, "b/%04d".formatted(i), new byte[]{1}));
        assertEquals(s3.getObjectsNames(BUCKET, "a/").size(), 1500);
        assertEquals(s3.getObjectsNames(BUCKET, "b/").size(), 10);
        assertEquals(s3.getObjectsNames(BUCKET, "").size(), 1510);
        assertEquals(s3.getObjectsNames(BUCKET, null).size(), 1510);
    }

    @Test(groups = {"selftest"}, description = "getAllObjectsInBucket возвращает ключи, а не S3Object.toString()")
    public void allObjectsAreKeys() {
        IntStream.range(0, 1001).forEach(i -> fake.put(BUCKET, "k/%04d".formatted(i), new byte[]{1}));
        List<String> all = s3.getAllObjectsInBucket(BUCKET);
        assertEquals(all.size(), 1001);
        assertEquals(all.get(0), "k/0000");
    }

    @Test(groups = {"selftest"}, description = "objectExists — headObject по точному ключу, без листинга")
    public void objectExistsUsesHeadObject() {
        fake.put(BUCKET, "dir/file.csv", new byte[]{1});
        assertTrue(s3.objectExists(BUCKET, "dir/file.csv"));
        assertFalse(s3.objectExists(BUCKET, "dir/file"));
        assertFalse(s3.objectExists(BUCKET, "dir/file.csv.bak"));
        assertEquals(fake.listCalls.get(), 0);
    }

    @Test(groups = {"selftest"}, description = "waitForObjectsNamesContain дожидается объекта, появившегося на 3-м headObject")
    public void waitsForObject() {
        fake.appearAfterHeads(BUCKET, "out/late.csv", new byte[]{1}, 2);
        assertTrue(s3.waitForObjectsNamesContain(BUCKET, "out/late.csv", 30));
        assertEquals(fake.headCalls.get(), 3);
    }

    @Test(groups = {"selftest"}, description = "waitForObjectsNamesContain: таймаут — false, как раньше")
    public void waitTimeoutReturnsFalse() {
        assertFalse(s3.waitForObjectsNamesContain(BUCKET, "out/never.csv", 2));
    }

    @Test(groups = {"selftest"}, description = "Ошибка S3, кроме 404 (403), — сразу исключение, не таймаут")
    public void otherS3ErrorFailsImmediately() {
        fake.forbid(BUCKET, "out/secret.csv");
        long start = System.nanoTime();
        S3Exception e = expectThrows(S3Exception.class, () -> s3.waitForObjectsNamesContain(BUCKET, "out/secret.csv", 30));
        assertEquals(e.statusCode(), 403);
        RuntimeException viaGet = expectThrows(RuntimeException.class, () -> s3.getObject(BUCKET, "out/secret.csv", 30));
        assertTrue(viaGet.getCause() instanceof S3Exception, String.valueOf(viaGet.getCause()));
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(10)) < 0, "должно упасть сразу");
    }

    @Test(groups = {"selftest"}, description = "getObject: каждый вызов — свой каталог, имя файла из ключа, содержимое объекта")
    public void getObjectWritesToUniqueDirectory() throws IOException {
        fake.put(BUCKET, "aggregation/result.csv", "first".getBytes(StandardCharsets.UTF_8));
        File first = s3.getObject(BUCKET, "aggregation/result.csv");
        createdDirectories.add(first.toPath().getParent());
        fake.put(BUCKET, "aggregation/result.csv", "second".getBytes(StandardCharsets.UTF_8));
        File second = s3.getObject(BUCKET, "aggregation/result.csv", 10);
        createdDirectories.add(second.toPath().getParent());

        assertEquals(first.getName(), "result.csv");
        assertEquals(second.getName(), "result.csv");
        assertNotEquals(first.getParentFile(), second.getParentFile());
        assertEquals(first.toPath().getParent().getParent(),
                Path.of(TEMP_FILES_FOLDER + FILE_SEPARATOR + S3Service.DOWNLOADED_FILES_FOLDER));
        assertEquals(Files.readString(first.toPath()), "first", "первый файл не перезаписан вторым вызовом");
        assertEquals(Files.readString(second.toPath()), "second");
    }

    @Test(groups = {"selftest"}, description = "getObject без объекта — RuntimeException с причиной")
    public void getMissingObjectFails() {
        RuntimeException e = expectThrows(RuntimeException.class, () -> s3.getObject(BUCKET, "no/such.csv"));
        assertTrue(e.getMessage().startsWith("Не удалось получить байты объекта 'no/such.csv'"), e.getMessage());
        assertNotNull(e.getCause());
        RuntimeException timeout = expectThrows(RuntimeException.class, () -> s3.getObject(BUCKET, "no/such.csv", 2));
        assertNotNull(timeout.getCause());
    }

    @Test(groups = {"selftest"}, description = "HTTP-клиент — публичный Apache5HttpClient (без сети)")
    public void httpClientIsApache5() {
        SdkHttpClient client = S3Service.createHttpClient();
        try {
            assertTrue(client instanceof Apache5HttpClient, client.getClass().getName());
        } finally {
            client.close();
        }
    }

    @Test(groups = {"selftest"}, description = "createUniqueDirectory: параллельные вызовы — разные каталоги")
    public void uniqueDirectoriesInParallel() throws Exception {
        Path parent = Files.createTempDirectory("unique-dirs");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Path>> futures = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                futures.add(pool.submit(() -> FileHelper.createUniqueDirectory(parent.resolve("nested").toString(), "x-")));
            }
            Set<Path> paths = new HashSet<>();
            for (Future<Path> future : futures) {
                Path path = future.get(30, TimeUnit.SECONDS);
                assertTrue(Files.isDirectory(path));
                assertEquals(path.getParent(), parent.resolve("nested"));
                paths.add(path);
            }
            assertEquals(paths.size(), 50);
        } finally {
            pool.shutdownNow();
        }
        createdDirectories.add(parent);
    }

    @Test(groups = {"selftest"}, description = "Общий клиент: closeSharedClient без созданного клиента — без ошибок, повторно тоже")
    public void closeSharedClientIsSafe() {
        S3Service.closeSharedClient();
        S3Service.closeSharedClient();
    }
}
