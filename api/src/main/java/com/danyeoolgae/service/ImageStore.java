package com.danyeoolgae.service;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.infra.storage.VideoStorage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 서버가 직접 받는 작은 사진(아이 사진, 장면 사진)의 검사와 저장. */
@Component
public class ImageStore {
    static final int MAX_BYTES = 2 * 1024 * 1024;
    static final int TTL = 3600;
    private static final Logger log = LoggerFactory.getLogger(ImageStore.class);

    private final VideoStorage storage;

    public ImageStore(VideoStorage storage) { this.storage = storage; }

    /** 접두사 아래에 새 이름으로 저장하고 키를 돌려준다. */
    public String save(String prefix, InputStream body) throws IOException {
        byte[] bytes = body.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "사진은 최대 2MB까지 올릴 수 있습니다.");
        }
        String ext = type(bytes);
        if (ext == null) throw new ApiException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_TYPE", "jpg, png, webp 사진만 올릴 수 있습니다.");
        String key = prefix + UUID.randomUUID() + "." + ext;
        storage.put(key, "jpg".equals(ext) ? "image/jpeg" : "image/" + ext, bytes);
        return key;
    }

    /** 1시간 동안 볼 수 있는 주소. 접두사 밖의 키는 서명하지 않는다. */
    public String url(String prefix, String key) {
        return key != null && key.startsWith(prefix) ? storage.presignGet(key, TTL) : null;
    }

    /** 이전 파일을 못 지워도 바꾸기는 성공이다. */
    public void remove(String key) {
        if (key == null) return;
        try {
            storage.delete(key);
        } catch (RuntimeException e) {
            log.warn("이전 사진을 지우지 못했습니다: {}", key, e);
        }
    }

    /** 요청 헤더가 아니라 파일 앞부분으로 형식을 확인한다. 아니면 null. */
    private static String type(byte[] b) {
        if (b.length < 12) return null;
        String head = new String(b, 0, 12, StandardCharsets.ISO_8859_1);
        if (head.startsWith("\u00ff\u00d8\u00ff")) return "jpg";
        if (head.startsWith("\u0089PNG\r\n")) return "png";
        return head.startsWith("RIFF") && head.startsWith("WEBP", 8) ? "webp" : null;
    }
}
