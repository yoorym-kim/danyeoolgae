package com.danyeoolgae.service;

import com.danyeoolgae.entity.AnalysisResult;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.entity.TrackAssignment;
import com.danyeoolgae.infra.storage.VideoStorage;
import com.danyeoolgae.repository.AnalysisResultRepository;
import com.danyeoolgae.repository.SessionCorrectionRepository;
import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.SessionPetRepository;
import com.danyeoolgae.repository.TrackAssignmentRepository;
import com.danyeoolgae.service.analysis.Corrections;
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
    public record UnseenSpan(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int startSec,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int endSec,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "마지막으로 보인 구역. 구역 밖이었으면 null") String lastZone) {}
    public record SessionEvidence(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "외출 영상 주소(1시간 유효). 보관 기간이 지나 지웠으면 null") String videoUrl,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "영상과 캡처를 지우는(또는 지운) 시각. 한국 시각") LocalDateTime videoExpiresAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "보관 기간이 지나 영상과 캡처를 지웠다") boolean videoDeleted,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<EvidenceMoment> moments,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이 외출의 분석에 쓴 구역. 따로 남기지 않은 예전 기록은 비어 있다") List<EvidenceZone> zones,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "시간 순서로 본 상태. 화면에 보이지 않은 시간은 들어 있지 않다") List<TimelineSpan> timeline,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "보이다가 안 보인 구간과 마지막으로 보인 곳. 그곳에 있었다는 추정이며 지표와 등급에는 쓰지 않는다") List<UnseenSpan> unseen) {}

    public enum SceneKind { REST, MOVE, PACING, WAIT, ABNORMAL }
    public record SessionScene(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SceneKind kind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "리포트의 근거로 고른 장면이면 그 이유. 아니면 비어 있다") List<Reason> reasons,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int startSec,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int endSec,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String zone,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String snapshotUrl) {}
    public record SessionScenes(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "외출 영상 주소(1시간 유효). 보관 기간이 지나 지웠으면 null") String videoUrl,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "보관 기간이 지나 영상과 캡처를 지웠다") boolean videoDeleted,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "시작 시각 순. 최대 60개") List<SessionScene> scenes) {}

    /** 한 화면에서 훑어볼 수 있는 수(제안값). */
    static final int MAX_SCENES = 60;

    private final AnalysisResultRepository results;
    private final TrackAssignmentRepository assignments;
    private final SessionPetRepository sessionPets;
    private final SessionCorrectionRepository corrections;
    private final VideoStorage storage;
    private final ObjectMapper om;
    private final DataCleanup cleanup;
    private final ZoneService zones;
    private final PetRepository pets;

    public EvidenceService(AnalysisResultRepository results, TrackAssignmentRepository assignments, VideoStorage storage, ObjectMapper om,
                           DataCleanup cleanup, ZoneService zones, SessionPetRepository sessionPets, SessionCorrectionRepository corrections, PetRepository pets) {
        this.pets = pets;
        this.sessionPets = sessionPets;
        this.corrections = corrections;
        this.results = results;
        this.assignments = assignments;
        this.storage = storage;
        this.om = om;
        this.cleanup = cleanup;
        this.zones = zones;
    }

    /** 이 아이의 원본 분석 결과. 여러 마리 세션이면 petId에 지정된 트랙만 합친다. */
    public JsonNode original(Session s, Long petId) {
        JsonNode payload = results.findBySessionId(s.getId()).stream().findFirst().map(this::read).orElse(om.createObjectNode());
        if (sessionPets.findBySessionIdIn(List.of(s.getId())).size() > 1) {
            Set<Integer> mine = assignments.findBySessionId(s.getId()).stream()
                .filter(a -> a.getPetId().equals(petId)).map(TrackAssignment::getTrackId).collect(Collectors.toSet());
            payload = Tracks.merge(payload, mine);
        }
        return payload;
    }

    /** 보호자가 고친 구간까지 덧씌운 결과. 지표도 같은 결과로 계산한다. */
    public JsonNode corrected(Session s, SessionMetrics m) {
        return Corrections.apply(original(s, m.getPetId()), corrections.of(s.getId(), m.getPetId()), m.getDurationSec());
    }

    /** 결과를 판단한 장면. 시작 시각 순서다. */
    public List<Evidence.Moment> moments(Session s, SessionMetrics m) {
        return Evidence.pick(corrected(s, m), pets.findById(m.getPetId()).map(Pet::getSpecies).orElse(null));
    }

    public SessionEvidence of(Session s, SessionMetrics m) {
        JsonNode payload = corrected(s, m);
        String species = pets.findById(m.getPetId()).map(Pet::getSpecies).orElse(null);
        boolean deleted = s.getFilesDeletedAt() != null;
        List<EvidenceMoment> moments = Evidence.pick(payload, species).stream().map(e -> new EvidenceMoment(e.reasons().stream().map(Reason::valueOf).toList(),
            e.startSec(), e.endSec(), e.zone(), deleted ? null : storage.presignSessionFile(s.getId(), e.snapshotKey(), VIDEO_TTL))).toList();
        return new SessionEvidence(deleted || s.getObjectKey() == null ? null : storage.presignGet(s.getObjectKey(), VIDEO_TTL),
            cleanup.videoExpiresAt(s.getCreatedAt()), deleted, moments, zones.of(s.getZonesJson()).stream().map(z -> new EvidenceZone(z.name(), z.polygon())).toList(),
            Evidence.timeline(payload, species).stream().map(t -> new TimelineSpan(TimelineKind.valueOf(t.kind()), t.startSec(), t.endSec())).toList(),
            Evidence.unseen(payload, m.getDurationSec()).stream().map(u -> new UnseenSpan(u.startSec(), u.endSec(), u.zone())).toList());
    }

    /** 리포트의 `주요 장면 더보기`. */
    public SessionScenes scenes(Session s, SessionMetrics m) {
        String species = pets.findById(m.getPetId()).map(Pet::getSpecies).orElse(null);
        boolean deleted = s.getFilesDeletedAt() != null;
        List<SessionScene> scenes = Evidence.scenes(corrected(s, m), species, MAX_SCENES).stream().map(e -> new SessionScene(SceneKind.valueOf(e.kind()),
            e.reasons().stream().map(Reason::valueOf).toList(), e.startSec(), e.endSec(), e.zone(),
            deleted ? null : storage.presignSessionFile(s.getId(), e.snapshotKey(), VIDEO_TTL))).toList();
        return new SessionScenes(deleted || s.getObjectKey() == null ? null : storage.presignGet(s.getObjectKey(), VIDEO_TTL), deleted, scenes);
    }

    private JsonNode read(AnalysisResult r) {
        try {
            return om.readTree(r.getPayload());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
