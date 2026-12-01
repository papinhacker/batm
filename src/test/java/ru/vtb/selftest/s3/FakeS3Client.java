package ru.vtb.selftest.s3;

import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.io.ByteArrayInputStream;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * S3Client в памяти для офлайн-тестов S3Service: листинг постранично (как S3, страница — pageSize ключей),
 * headObject (404 — NoSuchKeyException), getObject. Прочие методы — UnsupportedOperationException (поведение SDK).
 */
class FakeS3Client implements S3Client {

    private final int pageSize;
    private final Map<String, ConcurrentSkipListMap<String, byte[]>> buckets = new ConcurrentHashMap<>();
    /** ключ → сколько ещё вызовов headObject он «не существует» */
    private final Map<String, AtomicInteger> appearAfterHeads = new ConcurrentHashMap<>();
    private final Set<String> forbiddenKeys = ConcurrentHashMap.newKeySet();
    final AtomicInteger listCalls = new AtomicInteger();
    final AtomicInteger headCalls = new AtomicInteger();

    FakeS3Client(int pageSize) {
        this.pageSize = pageSize;
    }

    void put(String bucket, String key, byte[] value) {
        buckets.computeIfAbsent(bucket, b -> new ConcurrentSkipListMap<>()).put(key, value);
    }

    /** headObject вернёт 404 первые n раз, потом объект появится */
    void appearAfterHeads(String bucket, String key, byte[] value, int n) {
        put(bucket, key, value);
        appearAfterHeads.put(bucket + "/" + key, new AtomicInteger(n));
    }

    /** headObject по ключу — 403 */
    void forbid(String bucket, String key) {
        forbiddenKeys.add(bucket + "/" + key);
    }

    @Override
    public HeadObjectResponse headObject(HeadObjectRequest request) {
        headCalls.incrementAndGet();
        String id = request.bucket() + "/" + request.key();
        if (forbiddenKeys.contains(id)) {
            throw (S3Exception) S3Exception.builder().statusCode(403).message("Access Denied").build();
        }
        AtomicInteger hidden = appearAfterHeads.get(id);
        boolean visible = hidden == null || hidden.getAndDecrement() <= 0;
        byte[] value = buckets.getOrDefault(request.bucket(), new ConcurrentSkipListMap<>()).get(request.key());
        if (value == null || !visible) {
            throw NoSuchKeyException.builder().statusCode(404).message("Not Found").build();
        }
        return HeadObjectResponse.builder().contentLength((long) value.length).build();
    }

    @Override
    public ListObjectsV2Response listObjectsV2(ListObjectsV2Request request) {
        listCalls.incrementAndGet();
        NavigableMap<String, byte[]> objects = buckets.getOrDefault(request.bucket(), new ConcurrentSkipListMap<>());
        if (request.continuationToken() != null) {
            objects = objects.tailMap(request.continuationToken(), false);
        }
        String prefix = request.prefix() == null ? "" : request.prefix();
        List<S3Object> page = new ArrayList<>();
        String last = null;
        boolean truncated = false;
        for (Map.Entry<String, byte[]> entry : objects.entrySet()) {
            if (!entry.getKey().startsWith(prefix)) {
                continue;
            }
            if (page.size() == pageSize) {
                truncated = true;
                break;
            }
            page.add(S3Object.builder().key(entry.getKey()).size((long) entry.getValue().length).build());
            last = entry.getKey();
        }
        return ListObjectsV2Response.builder()
                .contents(page)
                .keyCount(page.size())
                .isTruncated(truncated)
                .nextContinuationToken(truncated ? last : null)
                .build();
    }

    @Override
    public <ReturnT> ReturnT getObject(GetObjectRequest request, ResponseTransformer<GetObjectResponse, ReturnT> transformer) {
        byte[] value = buckets.getOrDefault(request.bucket(), new ConcurrentSkipListMap<>()).get(request.key());
        if (value == null) {
            throw NoSuchKeyException.builder().statusCode(404).message("The specified key does not exist.").build();
        }
        try {
            return transformer.transform(GetObjectResponse.builder().contentLength((long) value.length).build(),
                    AbortableInputStream.create(new ByteArrayInputStream(value)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public String serviceName() {
        return "s3";
    }

    @Override
    public void close() {
    }
}
