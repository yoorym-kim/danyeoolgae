package com.danyeoolgae.infra.storage;

import com.danyeoolgae.global.exception.ApiException;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 내 PC에서만 S3 presigned URL 자리를 대신한다. storage.type=local이 아니면 만들어지지 않는다. */
@Hidden
@RestController
@RequestMapping(LocalVideoStorage.BASE)
@ConditionalOnProperty(name = "app.storage.type", havingValue = "local")
public class LocalStorageController {
    private final LocalVideoStorage storage;

    public LocalStorageController(LocalVideoStorage storage) { this.storage = storage; }

    /** partNumber가 있으면 멀티파트의 한 조각, 없으면 파일 전체. */
    @PutMapping("{*key}")
    public ResponseEntity<Void> put(@PathVariable String key, @RequestParam(required = false) Integer partNumber,
                                    HttpServletRequest request) throws IOException {
        String k = clean(key);
        String etag = storage.write(partNumber == null ? k : LocalVideoStorage.partKey(k, partNumber), request.getInputStream());
        return ResponseEntity.ok().header(HttpHeaders.ETAG, "\"" + etag + "\"").build();
    }

    /** Resource로 돌려주면 Range 요청(영상 구간 이동)은 스프링이 처리한다. */
    @GetMapping("{*key}")
    public ResponseEntity<Resource> get(@PathVariable String key) {
        Path file = storage.pathOf(clean(key));
        if (!Files.isRegularFile(file)) throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "파일을 찾을 수 없습니다.");
        return ResponseEntity.ok()
            .contentType(MediaTypeFactory.getMediaType(file.getFileName().toString()).orElse(MediaType.APPLICATION_OCTET_STREAM))
            .body(new FileSystemResource(file));
    }

    private String clean(String key) {
        String k = key.replaceFirst("^/+", "");
        try {
            storage.pathOf(k);
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "잘못된 경로입니다.");
        }
        return k;
    }
}
