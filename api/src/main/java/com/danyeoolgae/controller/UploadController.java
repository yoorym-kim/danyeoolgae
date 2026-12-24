package com.danyeoolgae.controller;

import com.danyeoolgae.entity.OutboxEvent;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionStatus;
import com.danyeoolgae.repository.OutboxRepository;
import com.danyeoolgae.repository.SessionRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.EventStream.SessionChanged;
import com.danyeoolgae.infra.storage.EtagMismatchException;
import com.danyeoolgae.infra.storage.VideoStorage;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** S3 멀티파트 업로드(S003). 브라우저가 파트 단위로 presigned URL에 직접 올린다. */
@RestController
@RequestMapping("/api/v1/sessions/{id}/upload")
public class UploadController {
    static final long MAX_BYTES = 5L * 1024 * 1024 * 1024;
    static final int PART_SIZE = 10 * 1024 * 1024;
    static final int PART_URL_TTL = 900;

    private final SessionRepository sessions;
    private final OutboxRepository outbox;
    private final VideoStorage storage;
    private final CurrentHousehold household;
    private final ApplicationEventPublisher events;

    public UploadController(SessionRepository sessions, OutboxRepository outbox, VideoStorage storage, CurrentHousehold household,
                            ApplicationEventPublisher events) {
        this.events = events;
        this.sessions = sessions;
        this.outbox = outbox;
        this.storage = storage;
        this.household = household;
    }

    public record StartRequest(@NotBlank String contentType, @NotNull Long sizeBytes) {}
    public record PartUrlsRequest(@NotEmpty @Size(max = 20) List<Integer> partNumbers) {}
    public record PartIn(@NotNull Integer partNumber, @NotBlank String etag) {}
    public record CompleteRequest(@NotEmpty @Valid List<PartIn> parts) {}

    public record UploadStarted(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String uploadId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int partSize, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int totalParts) {}
    public record StoredPart(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int partNumber, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String etag) {}
    public record UploadProgress(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String uploadId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int partSize, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int totalParts,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<StoredPart> uploadedParts,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "아직 올리지 않은 가장 앞 파트. 다 올렸으면 null") Integer nextPart) {}
    public record PartUrl(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int partNumber, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String url, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int expiresIn) {}
    public record PartUrls(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PartUrl> urls) {}
    public record UploadCompleted(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SessionStatus status, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean duplicate) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public ApiResponse<UploadStarted> start(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                  @Valid @RequestBody StartRequest r) {
        Session s = find(userId, id);
        if (!Set.of("video/mp4", "video/quicktime").contains(r.contentType())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_TYPE", "mp4 또는 mov만 올릴 수 있습니다.");
        }
        if (r.sizeBytes() <= 0) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "파일 크기가 올바르지 않습니다.");
        if (r.sizeBytes() > MAX_BYTES) throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "최대 5GB까지 올릴 수 있습니다.");
        if (s.getStatus() != SessionStatus.PLANNED || s.getUploadId() != null) throw invalidState();
        String ext = r.contentType().equals("video/mp4") ? "mp4" : "mov";
        String key = "sessions/" + s.getId() + "/" + UUID.randomUUID() + "." + ext;
        int total = (int) ((r.sizeBytes() + PART_SIZE - 1) / PART_SIZE);
        String uploadId = storage.start(key, r.contentType());
        s.startUpload(key, uploadId, r.contentType(), r.sizeBytes(), PART_SIZE, total);
        return ApiResponse.ok(new UploadStarted(uploadId, PART_SIZE, total));
    }

    /** S004 저장소에 실제로 올라간 파트. 이어 올리는 화면은 자기 기록보다 이 값을 믿는다. */
    @GetMapping
    public ApiResponse<UploadProgress> progress(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        Session s = find(userId, id);
        if (s.getStatus() != SessionStatus.PLANNED || s.getUploadId() == null) throw uploadNotFound();
        List<StoredPart> parts = storage.listParts(s.getObjectKey(), s.getUploadId()).stream()
            .map(p -> new StoredPart(p.partNumber(), p.etag())).toList();
        Set<Integer> done = parts.stream().map(StoredPart::partNumber).collect(Collectors.toSet());
        Integer next = IntStream.rangeClosed(1, s.getTotalParts()).filter(n -> !done.contains(n)).boxed().findFirst().orElse(null);
        return ApiResponse.ok(new UploadProgress(s.getUploadId(), s.getPartSize(), s.getTotalParts(), parts, next));
    }

    @PostMapping("/part-urls")
    public ApiResponse<PartUrls> partUrls(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                     @Valid @RequestBody PartUrlsRequest r) {
        Session s = find(userId, id);
        if (s.getStatus() != SessionStatus.PLANNED || s.getUploadId() == null) throw invalidState();
        for (int n : r.partNumbers()) {
            if (n < 1 || n > s.getTotalParts()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PART_NUMBER", "파트 번호는 1~" + s.getTotalParts() + " 이어야 합니다.");
            }
        }
        List<PartUrl> urls = r.partNumbers().stream().distinct()
            .map(n -> new PartUrl(n, storage.presignPart(s.getObjectKey(), s.getUploadId(), n, PART_URL_TTL), PART_URL_TTL))
            .toList();
        return ApiResponse.ok(new PartUrls(urls));
    }

    /** 멱등: 이미 완료된 세션에 같은 요청을 다시 보내면 duplicate=true로 현재 상태를 돌려준다. */
    @PostMapping("/complete")
    @Transactional
    public ApiResponse<UploadCompleted> complete(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                     @Valid @RequestBody CompleteRequest r) {
        Session s = find(userId, id);
        if (s.getUploadId() == null) throw invalidState();
        if (s.getStatus() != SessionStatus.PLANNED) {
            return ApiResponse.ok(new UploadCompleted(s.getId(), s.getStatus(), true));
        }
        Set<Integer> given = r.parts().stream().map(PartIn::partNumber).collect(Collectors.toCollection(TreeSet::new));
        if (given.stream().anyMatch(n -> n < 1 || n > s.getTotalParts())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PART_NUMBER", "파트 번호가 범위를 벗어났습니다.");
        }
        List<Integer> missing = IntStream.rangeClosed(1, s.getTotalParts()).boxed().filter(n -> !given.contains(n)).toList();
        if (!missing.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "PART_MISSING", "누락된 파트: " + missing);
        }
        try {
            storage.complete(s.getObjectKey(), s.getUploadId(),
                r.parts().stream().map(p -> new VideoStorage.Part(p.partNumber(), p.etag())).toList());
        } catch (EtagMismatchException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ETAG_MISMATCH", "파트 ETag가 맞지 않습니다. 해당 파트를 다시 올려 주세요.");
        }
        s.moveTo(SessionStatus.ENDED);
        outbox.save(OutboxEvent.analysisRequested(s));
        events.publishEvent(SessionChanged.of(s));
        return ApiResponse.ok(new UploadCompleted(s.getId(), s.getStatus(), false));
    }

    @DeleteMapping
    @Transactional
    public ApiResponse<Void> cancel(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        Session s = find(userId, id);
        if (s.getUploadId() == null) throw uploadNotFound();
        if (s.getStatus() != SessionStatus.PLANNED) throw invalidState();
        storage.abort(s.getObjectKey(), s.getUploadId());
        s.clearUpload();
        return ApiResponse.ok(null);
    }

    private Session find(Long userId, Long id) {
        return sessions.findByIdAndHouseholdId(id, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "세션을 찾을 수 없습니다."));
    }

    private ApiException uploadNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "UPLOAD_NOT_FOUND", "진행 중인 업로드가 없습니다.");
    }

    private ApiException invalidState() {
        return new ApiException(HttpStatus.CONFLICT, "INVALID_SESSION_STATE", "현재 세션 상태에서는 할 수 없습니다.");
    }
}
