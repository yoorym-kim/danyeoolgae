package com.danyeoolgae.service;

import com.danyeoolgae.entity.AnalysisResult;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.entity.SessionPet;
import com.danyeoolgae.entity.SessionStatus;
import com.danyeoolgae.entity.TrackAssignment;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.infra.storage.VideoStorage;
import com.danyeoolgae.repository.AnalysisResultRepository;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.repository.SessionPetRepository;
import com.danyeoolgae.repository.SessionRepository;
import com.danyeoolgae.repository.TrackAssignmentRepository;
import com.danyeoolgae.service.analysis.Tracks;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** P004 개체 지정: 추적 트랙을 반려동물에게 지정하고 아이별 지표를 계산한다. */
@Service
public class TrackService {
    static final int THUMBNAIL_TTL = 900;

    public record Track(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int trackId,
                        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Long petId,
                        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int visibleSec,
                        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int firstSeenSec,
                        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String thumbnailUrl) {}

    private final SessionRepository sessions;
    private final SessionPetRepository sessionPets;
    private final AnalysisResultRepository results;
    private final TrackAssignmentRepository assignments;
    private final SessionMetricsRepository metrics;
    private final MetricsService metricsService;
    private final VideoStorage storage;
    private final ObjectMapper om;

    public TrackService(SessionRepository sessions, SessionPetRepository sessionPets, AnalysisResultRepository results,
                        TrackAssignmentRepository assignments, SessionMetricsRepository metrics, MetricsService metricsService,
                        VideoStorage storage, ObjectMapper om) {
        this.sessions = sessions;
        this.sessionPets = sessionPets;
        this.results = results;
        this.assignments = assignments;
        this.metrics = metrics;
        this.metricsService = metricsService;
        this.storage = storage;
        this.om = om;
    }

    @Transactional(readOnly = true)
    public List<Track> tracks(Long householdId, Long sessionId) {
        Session s = sessions.findByIdAndHouseholdId(sessionId, householdId).orElseThrow(TrackService::sessionNotFound);
        requireAnalyzed(s);
        return view(s.getId(), payload(result(s.getId())), assigned(s.getId()));
    }

    /**
     * 세션 전체 지정을 한 번에 바꾼다. 빠졌거나 petId가 null인 트랙은 무시한다. 저장된 지정과 같으면 아무것도 하지 않는다.
     * 한계: 이 세션 뒤의 세션에 이미 저장된 기준선·불안지수는 다시 계산하지 않는다.
     *
     * @param requested trackId → petId(null 가능)
     */
    @Transactional
    public List<Track> assign(Long householdId, Long sessionId, Map<Integer, Long> requested) {
        Session s = sessions.lock(sessionId, householdId).orElseThrow(TrackService::sessionNotFound);
        requireAnalyzed(s);
        Set<Long> pets = sessionPets.findBySessionIdIn(List.of(s.getId())).stream().map(SessionPet::getPetId).collect(Collectors.toSet());
        if (pets.size() < 2) throw invalid("한 마리 세션은 개체 지정이 필요 없습니다.");
        AnalysisResult result = result(s.getId());
        JsonNode payload = payload(result);
        Set<Integer> known = Tracks.summarize(payload).keySet();
        Map<Integer, Long> next = new TreeMap<>();
        for (var e : requested.entrySet()) {
            if (!known.contains(e.getKey())) {
                throw new ApiException(HttpStatus.NOT_FOUND, "TRACK_NOT_FOUND", "트랙을 찾을 수 없습니다.");
            }
            if (e.getValue() == null) continue;
            if (!pets.contains(e.getValue())) throw invalid("이 세션의 반려동물이 아닙니다.");
            next.put(e.getKey(), e.getValue());
        }
        if (known.isEmpty()) return List.of(); // 트랙 없는 세션의 UNKNOWN 행은 지정으로 바뀌지 않는다
        // 지표 행의 아이까지 지정과 맞아야 '변화 없음'이다. 예전의 첫째 아이 행은 지정이 비어 있어도 지운다.
        boolean unchanged = next.equals(assigned(s.getId())) && metrics.findBySessionId(s.getId()).stream()
            .map(SessionMetrics::getPetId).collect(Collectors.toSet()).equals(Set.copyOf(next.values()));
        if (unchanged) return view(s.getId(), payload, next);

        int durationSec = durationOf(result, payload);
        assignments.deleteBySessionId(s.getId());
        next.forEach((track, pet) -> assignments.save(new TrackAssignment(s.getId(), track, pet)));
        metrics.deleteBySessionId(s.getId());
        Map<Long, Set<Integer>> byPet = new TreeMap<>();
        next.forEach((track, pet) -> byPet.computeIfAbsent(pet, k -> new LinkedHashSet<>()).add(track));
        byPet.forEach((pet, tracks) -> metricsService.compute(s, pet, Tracks.merge(payload, tracks), durationSec));
        return view(s.getId(), payload, next);
    }

    private List<Track> view(Long sessionId, JsonNode payload, Map<Integer, Long> assigned) {
        List<Track> out = new ArrayList<>();
        Tracks.summarize(payload).values().forEach(t -> out.add(new Track(t.trackId(), assigned.get(t.trackId()),
            t.visibleSec(), t.firstSeenSec(), thumbnail(sessionId, t.thumbnailKey()))));
        return out;
    }

    /** 워커가 준 키라도 그 세션의 접두사 밖이면 서명하지 않는다. */
    private String thumbnail(Long sessionId, String key) {
        if (key == null || !key.startsWith("sessions/" + sessionId + "/") || key.contains("..")) return null;
        return storage.presignGet(key, THUMBNAIL_TTL);
    }

    private Map<Integer, Long> assigned(Long sessionId) {
        Map<Integer, Long> m = new HashMap<>();
        assignments.findBySessionId(sessionId).forEach(a -> m.put(a.getTrackId(), a.getPetId()));
        return m;
    }

    /** 길이를 저장하기 전의 결과는 기존 지표 행, 그것도 없으면 마지막 이벤트 시각을 쓴다. */
    private int durationOf(AnalysisResult result, JsonNode payload) {
        if (result.getDurationSec() != null) return result.getDurationSec();
        List<SessionMetrics> rows = metrics.findBySessionId(result.getSessionId());
        if (!rows.isEmpty()) return rows.get(0).getDurationSec();
        int end = 1;
        for (JsonNode e : payload.path("events")) end = Math.max(end, e.path("endSec").asInt());
        return end;
    }

    private AnalysisResult result(Long sessionId) {
        return results.findBySessionId(sessionId).stream().findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "분석 결과를 찾을 수 없습니다."));
    }

    private JsonNode payload(AnalysisResult r) {
        try {
            return om.readTree(r.getPayload());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void requireAnalyzed(Session s) {
        if (s.getStatus() != SessionStatus.ANALYZED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_SESSION_STATE", "분석이 끝난 세션만 볼 수 있습니다.");
        }
    }

    private static ApiException sessionNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "세션을 찾을 수 없습니다.");
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", message);
    }

    /** 지정이 필요한 세션: 트랙이 있는데 아직 아무 아이의 지표도 없다. 호출 쪽에서 다견·분석 완료만 넘긴다. */
    @Transactional(readOnly = true)
    public Set<Long> withTracks(java.util.Collection<Long> sessionIds) {
        if (sessionIds.isEmpty()) return Set.of();
        return results.findBySessionIdIn(sessionIds).stream()
            .filter(r -> !Tracks.summarize(payload(r)).isEmpty())
            .map(AnalysisResult::getSessionId).collect(Collectors.toSet());
    }
}
