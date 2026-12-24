package com.danyeoolgae.infra.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 내 PC에서 S3 대신 임시 폴더에 저장한다(app.storage.type=local). 주소는 {@link LocalStorageController}가 받는다.
 * 서명·인증이 없으므로 배포에서 쓰지 않는다. 메모리 DB와 수명이 같도록 시작할 때 비운다.
 */
@Component
@ConditionalOnProperty(name = "app.storage.type", havingValue = "local")
public class LocalVideoStorage implements VideoStorage {
    static final String BASE = "/api/v1/local-storage/";
    private final Path root = Path.of(System.getProperty("java.io.tmpdir"), "danyeoolgae-local-storage").toAbsolutePath().normalize();

    public LocalVideoStorage() throws IOException {
        if (Files.exists(root)) {
            try (Stream<Path> old = Files.walk(root)) {
                for (Path p : old.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        Files.createDirectories(root);
    }

    /** 폴더 밖을 가리키는 키는 거부한다. */
    Path pathOf(String key) {
        Path p = root.resolve(key).normalize();
        if (!p.startsWith(root) || p.equals(root)) throw new IllegalArgumentException("잘못된 키");
        return p;
    }

    /** 저장하고 ETag(MD5)를 돌려준다. */
    String write(String key, InputStream in) {
        try {
            Path target = pathOf(key);
            Files.createDirectories(target.getParent());
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            Files.copy(new DigestInputStream(in, md5), target, StandardCopyOption.REPLACE_EXISTING);
            return HexFormat.of().formatHex(md5.digest());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String partKey(String key, int partNumber) { return key + ".part" + partNumber; }

    @Override
    public String start(String objectKey, String contentType) { return UUID.randomUUID().toString(); }

    @Override
    public String presignPart(String objectKey, String uploadId, int partNumber, int ttlSeconds) {
        return BASE + objectKey + "?partNumber=" + partNumber;
    }

    @Override
    public String presignGet(String objectKey, int ttlSeconds) { return BASE + objectKey; }

    @Override
    public void complete(String objectKey, String uploadId, List<Part> parts) {
        List<Part> sorted = parts.stream().sorted(Comparator.comparingInt(Part::partNumber)).toList();
        try {
            for (Part p : sorted) {
                Path file = pathOf(partKey(objectKey, p.partNumber()));
                if (!Files.exists(file) || !md5(file).equals(p.etag().replace("\"", ""))) {
                    throw new EtagMismatchException("part " + p.partNumber());
                }
            }
            try (OutputStream out = Files.newOutputStream(pathOf(objectKey))) {
                for (Part p : sorted) Files.copy(pathOf(partKey(objectKey, p.partNumber())), out);
            }
            for (Part p : sorted) Files.delete(pathOf(partKey(objectKey, p.partNumber())));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String md5(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            new DigestInputStream(in, md5).transferTo(OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(md5.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public List<Part> listParts(String objectKey, String uploadId) {
        Path dir = pathOf(objectKey).getParent();
        if (!Files.exists(dir)) return List.of();
        String prefix = pathOf(objectKey).getFileName() + ".part";
        List<Part> parts = new java.util.ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : files.filter(f -> f.getFileName().toString().startsWith(prefix)).toList()) {
                parts.add(new Part(Integer.parseInt(p.getFileName().toString().substring(prefix.length())), md5(p)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return parts.stream().sorted(Comparator.comparingInt(Part::partNumber)).toList();
    }

    @Override
    public void abort(String objectKey, String uploadId) {
        // 남은 파트는 다음에 서버를 켤 때 지운다
    }

    @Override
    public void put(String objectKey, String contentType, byte[] bytes) {
        write(objectKey, new java.io.ByteArrayInputStream(bytes));
    }

    @Override
    public void delete(String objectKey) {
        try {
            Files.deleteIfExists(pathOf(objectKey));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void deletePrefix(String prefix) {
        Path dir = pathOf(prefix);
        if (!Files.exists(dir)) return;
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path p : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
