package ru.vtb.selftest.s3;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;
import ru.vtb.core.utils.S3Service;
import ru.vtb.selftest.support.DockerSupport;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import static org.testng.Assert.*;

/**
 * S3Service на настоящем S3-совместимом хранилище (Testcontainers, minio/minio с Docker Hub) и том же
 * HTTP-клиенте, что на стенде (Apache5HttpClient). Без Docker тесты пропускаются.
 */
public class S3ServiceMinioContainerTest {

    private static final String IMAGE = "minio/minio:RELEASE.2023-09-04T19-57-37Z";
    private static final String USER = "selftest";
    private static final String PASSWORD = "selftest-secret";
    private static final String BUCKET = "selftest";

    private GenericContainer<?> minio;
    private S3Client client;
    private S3Service s3;

    @BeforeClass(alwaysRun = true)
    public void startMinio() {
        DockerSupport.requireDocker();
        minio = new GenericContainer<>(DockerImageName.parse(IMAGE))
                .withEnv("MINIO_ROOT_USER", USER)
                .withEnv("MINIO_ROOT_PASSWORD", PASSWORD)
                .withCommand("server", "/data")
                .withExposedPorts(9000)
                .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));
        minio.start();
        client = S3Client.builder()
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(USER, PASSWORD)))
                .endpointOverride(URI.create("http://" + minio.getHost() + ":" + minio.getMappedPort(9000)))
                .httpClient(S3Service.createHttpClient())
                .forcePathStyle(true)
                .build();
        s3 = new S3Service(client);
        s3.createBucket(BUCKET);
        IntStream.range(0, 1200).parallel().forEach(i -> client.putObject(
                PutObjectRequest.builder().bucket(BUCKET).key("many/obj-%04d".formatted(i)).build(),
                RequestBody.fromString("v" + i)));
    }

    @AfterClass(alwaysRun = true)
    public void stopMinio() {
        if (client != null) {
            client.close();
        }
        if (minio != null) {
            minio.stop();
        }
    }

    @Test(groups = {"selftest"}, description = "Листинг больше 1000 ключей — все ключи; prefix; getAllObjectsInBucket — ключи")
    public void listsMoreThanOnePage() {
        List<String> names = s3.getObjectsNames(BUCKET, "many/");
        assertEquals(names.size(), 1200);
        assertTrue(names.contains("many/obj-1199"));
        assertTrue(s3.getAllObjectsInBucket(BUCKET).containsAll(names));
        assertTrue(s3.getObjectsNames(BUCKET).size() >= 1200);
    }

    @Test(groups = {"selftest"}, description = "headObject на реальном 404 — false; объект есть — true; ожидание по точному ключу")
    public void existsAndWait() throws IOException {
        assertTrue(s3.objectExists(BUCKET, "many/obj-0001"));
        assertFalse(s3.objectExists(BUCKET, "many/obj-"));
        assertFalse(s3.waitForObjectsNamesContain(BUCKET, "many/missing", 2));

        Path dir = Files.createTempDirectory("s3-put");
        File file = Files.writeString(dir.resolve("put.csv"), "payload").toFile();
        s3.putObject(BUCKET, "in/", file);
        assertTrue(s3.waitForObjectsNamesContain(BUCKET, "in/put.csv", 10));
    }

    @Test(groups = {"selftest"}, description = "getObject — содержимое объекта в своём каталоге")
    public void getObject() throws IOException {
        File file = s3.getObject(BUCKET, "many/obj-0042", 10);
        try {
            assertEquals(file.getName(), "obj-0042");
            assertEquals(Files.readString(file.toPath(), StandardCharsets.UTF_8), "v42");
        } finally {
            Files.deleteIfExists(file.toPath());
            Files.deleteIfExists(file.toPath().getParent());
        }
    }
}
