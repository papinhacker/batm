package ru.vtb.core.utils;

import org.awaitility.Awaitility;
import org.awaitility.core.ConditionTimeoutException;
import ru.vtb.core.common.EnvConstants;
import ru.vtb.core.common.Log;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.SdkHttpConfigurationOption;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.awssdk.utils.AttributeMap;

import java.io.File;
import java.net.URI;
import java.nio.file.Path;
import java.util.Objects;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.awaitility.pollinterval.FibonacciPollInterval.fibonacci;
import static ru.vtb.core.common.EnvConstants.FILE_SEPARATOR;
import static ru.vtb.core.common.EnvConstants.TEMP_FILES_FOLDER;

/**
 * Работа с S3 стенда.
 * <p>
 * Один {@link S3Client} на прогон: создаётся при первом обращении к S3, закрывается
 * {@link #closeSharedClient()} в TestNGListener.onFinish (следующий сьют в той же JVM создаст его заново).
 * Сам S3Service — лёгкая обёртка, создавать её можно сколько угодно раз.
 */
public class S3Service {

    /** Подкаталог TEMP_FILES_FOLDER для скачанных объектов */
    public static final String DOWNLOADED_FILES_FOLDER = "downloadedFiles";

    private static S3Client sharedClient;
    /** HTTP-клиент, переданный в S3Client.builder().httpClient(...): S3Client.close() его не закрывает */
    private static SdkHttpClient sharedHttpClient;

    /** null — общий клиент прогона */
    private final S3Client injectedClient;

    public S3Service() {
        this.injectedClient = null;
    }

    /**
     * Для офлайн-тестов: свой клиент (его закрывает тот, кто создал).
     */
    public S3Service(S3Client s3Client) {
        this.injectedClient = Objects.requireNonNull(s3Client);
    }

    private S3Client s3Client() {
        return injectedClient != null ? injectedClient : sharedClient();
    }

    private static synchronized S3Client sharedClient() {
        if (sharedClient == null) {
            SdkHttpClient httpClient = createHttpClient();
            try {
                sharedClient = createClient(httpClient);
            } catch (RuntimeException e) {
                httpClient.close();
                throw e;
            }
            sharedHttpClient = httpClient;
        }
        return sharedClient;
    }

    /**
     * Закрывает общий клиент прогона (TestNGListener.onFinish).
     */
    public static synchronized void closeSharedClient() {
        S3Client client = sharedClient;
        SdkHttpClient httpClient = sharedHttpClient;
        sharedClient = null;
        sharedHttpClient = null;
        try {
            if (client != null) {
                client.close();
            }
        } finally {
            if (httpClient != null) {
                httpClient.close();
            }
        }
    }

    /**
     * HTTP-клиент S3: публичный Apache5HttpClient. Проверка сертификатов отключена — CA-сертификата контура нет.
     */
    public static SdkHttpClient createHttpClient() {
        return Apache5HttpClient.builder()
                .buildWithDefaults(AttributeMap.builder()
                        .put(SdkHttpConfigurationOption.TRUST_ALL_CERTIFICATES, true)
                        .build());
    }

    private static S3Client createClient(SdkHttpClient httpClient) {
        return S3Client.builder()
                .region(Region.of(EnvConstants.S3_REGION))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(EnvConstants.getEncryptedProperty("s3.access.key"),
                                EnvConstants.getEncryptedProperty("s3.secret.key"))))
                .endpointOverride(
                        URI.create(EnvConstants.S3_PROTOCOL + "://" + EnvConstants.S3_URI + ":" + EnvConstants.S3_PORT))
                .httpClient(httpClient)
                .forcePathStyle(true)
                .build();
    }

    public boolean doesBucketExist(String bucketName) {
        Log.step(String.format("Проверяем существаоание баккета: '%s'", bucketName));
        HeadBucketRequest headBucketRequest = HeadBucketRequest.builder()
                .bucket(bucketName)
                .build();

        try {
            s3Client().headBucket(headBucketRequest);
            return true;
        } catch (NoSuchBucketException e) {
            return false;
        }
    }

    public void createBucket(String bucketName) {
        Log.step(String.format("Создаём нового баккета: '%s'", bucketName));
        CreateBucketRequest bucketRequest = CreateBucketRequest.builder()
                .bucket(bucketName)
                .build();

        s3Client().createBucket(bucketRequest);
    }

    public void deleteBucket(String bucketName) {
        Log.step(String.format("Удаляем баккет: '%s'", bucketName));
        try {
            DeleteBucketRequest deleteBucketRequest = DeleteBucketRequest.builder()
                    .bucket(bucketName)
                    .build();

            s3Client().deleteBucket(deleteBucketRequest);
            Log.info(String.format("Баккет '%s' успешно удалён", bucketName));
        } catch (S3Exception e) {
            Log.warning(String.format("Не удалось удалить баккет: '%s' по причине %s", bucketName, e.awsErrorDetails()
                    .errorMessage()));
        }
    }

    public PutObjectResponse putObject(String bucketName, String keyPrefix, java.io.File file) {
        String fullKey = keyPrefix + file.getName();
        Log.step(String.format(
                "Отправляем в s3 файл '%s' в объект '%s' баккета '%s'", file.getName(), fullKey, bucketName));
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(bucketName)
                .key(fullKey)
                .build();

        return s3Client().putObject(request, Path.of(file.toURI()));
    }

    /**
     * Ждёт объект с точным ключом (headObject).
     *
     * @return true — объект есть; false — не появился за timeoutInSecs (warning в лог)
     */
    public boolean waitForObjectsNamesContain(String bucketName, String objectKey, long timeoutInSecs) {
        Log.step(String.format(
                "Ожидаем в s3 появление файла '%s' в баккете '%s'", objectKey, bucketName));
        try {
            awaitObject(bucketName, objectKey, timeoutInSecs);
        } catch (ConditionTimeoutException e) {
            Log.debug(getObjectsNames(bucketName, keyDirectory(objectKey)));
            Log.warning("Не удалось дождаться появления объекта '%s' в баккете '%s'".formatted(objectKey, bucketName));
            return false;
        }
        return true;
    }

    /**
     * @return есть ли объект с точным ключом (headObject); ошибка S3, кроме «нет такого ключа», — исключение
     */
    public boolean objectExists(String bucketName, String objectKey) {
        try {
            s3Client().headObject(HeadObjectRequest.builder()
                    .bucket(bucketName)
                    .key(objectKey)
                    .build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    private void awaitObject(String bucketName, String objectKey, long timeoutInSecs) {
        Awaitility.await().pollInSameThread()
                .timeout(timeoutInSecs, TimeUnit.SECONDS)
                .pollInterval(fibonacci(TimeUnit.SECONDS).offset(2))
                .until(() -> objectExists(bucketName, objectKey));
    }

    /**
     * @return ключи всех объектов бакета (все страницы листинга)
     */
    public List<String> getObjectsNames(String bucketName) {
        return getObjectsNames(bucketName, null);
    }

    /**
     * @param prefix префикс ключа (null или пустой — все объекты)
     * @return ключи объектов с префиксом (все страницы листинга)
     */
    public List<String> getObjectsNames(String bucketName, String prefix) {
        ListObjectsV2Request.Builder request = ListObjectsV2Request.builder()
                .bucket(bucketName);
        if (prefix != null && !prefix.isEmpty()) {
            request.prefix(prefix);
        }
        return s3Client().listObjectsV2Paginator(request.build()).contents().stream().map(S3Object::key).toList();
    }

    private static String keyDirectory(String objectKey) {
        int slash = objectKey.lastIndexOf('/');
        return slash < 0 ? null : objectKey.substring(0, slash + 1);
    }

    public File getObject(String bucketName, String objectKey, long... timeoutInSecs) {
        Log.step(String.format(
                "Получаем данные из объекта '%s' баккета '%s'", objectKey, bucketName));
        try {
            GetObjectRequest objectRequest = GetObjectRequest.builder()
                    .bucket(bucketName)
                    .key(objectKey)
                    .build();

            if (timeoutInSecs.length > 0) {
                awaitObject(bucketName, objectKey, timeoutInSecs[0]);
            }

            ResponseBytes<GetObjectResponse> response = s3Client().getObjectAsBytes(objectRequest);

            String[] arr = objectKey.split("/");
            String filename = arr[arr.length - 1];
            // свой каталог на каждый вызов: параллельные тесты с одинаковым именем файла не перетирают друг друга
            Path directory = FileHelper.createUniqueDirectory(
                    TEMP_FILES_FOLDER + FILE_SEPARATOR + DOWNLOADED_FILES_FOLDER, "s3-");
            File file = FileHelper.writeFile(response.asByteArray(), directory.resolve(filename).toString());
            Log.info(String.format(
                    "Байты объекта '%s' баккета '%s' успешно записаны в файл '%s'", objectKey, bucketName, file));
            return file;
        } catch (S3Exception | ConditionTimeoutException e) {
            throw new RuntimeException(String.format("Не удалось получить байты объекта '%s' из баккета '%s' по причине:%n%s",
                    objectKey, bucketName, e.getMessage()), e);
        }
    }

    public CopyObjectResponse copyObject(
            String sourceBucketName,
            String sourceKey,
            String destinationBucketName,
            String destinationKey) {
        Log.step(String.format("Копируем объект '%s' баккета '%s' в объект '%s' баккета '%s'",
                sourceKey, sourceBucketName, destinationKey, destinationBucketName));
        CopyObjectRequest copyObjectRequest = CopyObjectRequest.builder()
                .sourceBucket(sourceBucketName)
                .sourceKey(sourceKey)
                .destinationBucket(destinationBucketName)
                .destinationKey(destinationKey)
                .build();

        return s3Client().copyObject(copyObjectRequest);
    }

    public void deleteObject(String bucketName, String objectKey) {
        Log.step(String.format(
                "Удаляем объект '%s' баккета '%s'", objectKey, bucketName));
        DeleteObjectRequest deleteObjectRequest = DeleteObjectRequest.builder()
                .bucket(bucketName)
                .key(objectKey)
                .build();

        s3Client().deleteObject(deleteObjectRequest);
    }

    public void deleteObjects(String bucketName, List<String> keys) {
        Log.step(String.format(
                "Удаляем объекты '%s' баккета '%s'", keys, bucketName));
        ArrayList<ObjectIdentifier> toDelete = new ArrayList<>();
        for (String objKey : keys) {
            toDelete.add(ObjectIdentifier.builder()
                    .key(objKey)
                    .build());
        }

        DeleteObjectsRequest deleteObjectRequest = DeleteObjectsRequest.builder()
                .bucket(bucketName)
                .delete(Delete.builder()
                        .objects(toDelete).build()).build();

        s3Client().deleteObjects(deleteObjectRequest);
    }

    public List<String> getBucketsNames() {
        Log.step("Получаем имена всех баккетов в хранилище");
        ListBucketsResponse listBucketsResponse = s3Client().listBuckets();
        return listBucketsResponse.buckets().stream().map(Bucket::name).toList();
    }

    public List<String> getAllObjectsInBucket(String bucketName) {
        Log.step(String.format("Получаем имена всех объектов из баккета '%s'", bucketName));
        String nextContinuationToken = null;
        List<String> result = new ArrayList<>();
        do {
            ListObjectsV2Request.Builder requestBuilder = ListObjectsV2Request.builder()
                    .bucket(bucketName)
                    .continuationToken(nextContinuationToken);

            ListObjectsV2Response response = s3Client().listObjectsV2(requestBuilder.build());
            nextContinuationToken = response.nextContinuationToken();

            response.contents().forEach(o -> result.add(o.key()));
        } while (nextContinuationToken != null);
        return result;
    }
}
