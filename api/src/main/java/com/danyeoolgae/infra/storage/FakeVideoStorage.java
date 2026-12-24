package com.danyeoolgae.infra.storage;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** AWS 없이 개발·테스트할 때 쓰는 구현(app.storage.type=fake). ETag는 "etag-{uploadId}-{partNumber}". */
@Component
@ConditionalOnProperty(name = "app.storage.type", havingValue = "fake")
public class FakeVideoStorage implements VideoStorage {
    /** uploadId → 1번부터 몇 개까지 올라갔는지. 테스트에서 정한다. */
    public final Map<String, Integer> uploaded = new ConcurrentHashMap<>();

    public static String etagOf(String uploadId, int partNumber) { return "etag-" + uploadId + "-" + partNumber; }

    @Override
    public String start(String objectKey, String contentType) {
        return "u-" + Integer.toHexString(objectKey.hashCode());
    }

    @Override
    public String presignPart(String objectKey, String uploadId, int partNumber, int ttlSeconds) {
        return "fake://" + objectKey + "?uploadId=" + uploadId + "&partNumber=" + partNumber;
    }

    @Override
    public String presignGet(String objectKey, int ttlSeconds) {
        return "fake://" + objectKey;
    }

    @Override
    public void complete(String objectKey, String uploadId, List<Part> parts) {
        for (Part p : parts) {
            if (!etagOf(uploadId, p.partNumber()).equals(p.etag())) {
                throw new EtagMismatchException("part " + p.partNumber());
            }
        }
    }

    @Override
    public List<Part> listParts(String objectKey, String uploadId) {
        return IntStream.rangeClosed(1, uploaded.getOrDefault(uploadId, 0)).mapToObj(n -> new Part(n, etagOf(uploadId, n))).toList();
    }

    @Override
    public void abort(String objectKey, String uploadId) {}

    @Override
    public void put(String objectKey, String contentType, byte[] bytes) {}

    @Override
    public void delete(String objectKey) {}

    @Override
    public void deletePrefix(String prefix) {}
}
