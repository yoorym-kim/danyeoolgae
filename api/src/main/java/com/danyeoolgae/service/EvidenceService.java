package com.danyeoolgae.service;

import com.danyeoolgae.entity.AnalysisResult;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.TrackAssignment;
import com.danyeoolgae.infra.storage.VideoStorage;
import com.danyeoolgae.repository.AnalysisResultRepository;
import com.danyeoolgae.repository.TrackAssignmentRepository;
import com.danyeoolgae.service.analysis.Evidence;
import com.danyeoolgae.service.analysis.Tracks;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** R009 리포트의 근거 장면: 결과가 나온 영상 구간과 볼 수 있는 주소. */
@Service
public class EvidenceService {
    /** 긴 영상을 보는 동안 주소가 끊기지 않게 썸네일보다 길게 둔다. */
    static final int VIDEO_TTL = 3600;

    public enum Reason { ONSET, DOOR, PACING, ABNORMAL, CALM, REST, ACTIVE }
    public record EvidenceMoment(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이 구간을 고른 이유") List<Reason> reasons,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int startSec,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int endSec,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String zone,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "그 구간의 캡처 주소. 워커가 만들지 않았으면 null") String snapshotUrl) {}
    public record EvidenceZone(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "영상 화면을 0~1로 본 꼭짓점 [x, y]") List<List<Double>> polygon) {}
    public enum TimelineKind { REST, MOVE, PACING, WAIT }
    public record TimelineSpan(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) TimelineKind kind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int startSec,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int endSec) {}
    public record SessionEvidence(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "외출 영상 주소(1시간 유효). 보관 기간이 지나 지웠으면 null") String videoUrl,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "영상과 캡처를 지우는(또는 지운) 시각. 한국 시각") LocalDateTime videoExpiresAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "보관 기간이 지나 영상과 캡처를 지웠다") boolean videoDeleted,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<EvidenceMoment> moments,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이 외출의 분석에 쓴 구역. 따로 남기지 않은 예전 기록은 비어 있다") List<EvidenceZone> zones,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "시간 순서로 본 상태. 화면에 보이지 않은 시간은 들어 있지 않다") List<TimelineSpan> timeline) {}

    private final AnalysisResultRepository results;
    private final TrackAssignmentRepository assignments;
    private final VideoStorage storage;
    private final ObjectMapper om;
    private final DataCleanup cleanup;
    private final ZoneService zones;

    public EvidenceService(AnalysisResultRepository results, TrackAssignmentRepository assignments, VideoStorage storage, ObjectMapper om,
                           DataCleanup cleanup, ZoneService zones) {
        this.results = results;
        this.assignments = assignments;
        this.storage = storage;
        this.om = om;
        this.cleanup = cleanup;
        this.zones = zones;
    }

    /** @param multi 여러 마리 세션이면 petId에 지정된 트랙만 본다. */
    public SessionEvidence of(Session s, Long petId, boolean multi) {
        JsonNode payload = results.findBySessionId(s.getId()).stream().findFirst().map(this::read).orElse(om.createObjectNode());
        if (multi) {
            Set<Integer> mine = assignments.findBySessionId(s.getId()).stream()
                .filter(a -> a.getPetId().equals(petId)).map(TrackAssignment::getTrackId).collect(Collectors.toSet());
            payload = Tracks.merge(payload, mine);
        }
        boolean deleted = s.getFilesDeletedAt() != null;
        List<EvidenceMoment> moments = Evidence.pick(payload).stream().map(m -> new EvidenceMoment(m.reasons().stream().map(Reason::valueOf).toList(),
            m.startSec(), m.endSec(), m.zone(), deleted ? null : storage.presignSessionFile(s.getId(), m.snapshotKey(), VIDEO_TTL))).toList();
        return new SessionEvidence(deleted || s.getObjectKey() == null ? null : storage.presignGet(s.getObjectKey(), VIDEO_TTL),
            cleanup.videoExpiresAt(s.getCreatedAt()), deleted, moments, zones.of(s.getZonesJson()).stream().map(z -> new EvidenceZone(z.name(), z.polygon())).toList(),
            Evidence.timeline(payload).stream().map(t -> new TimelineSpan(TimelineKind.valueOf(t.kind()), t.startSec(), t.endSec())).toList());
    }

    private JsonNode read(AnalysisResult r) {
        try {
            return om.readTree(r.getPayload());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
