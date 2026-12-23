package com.danyeoolgae.controller;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.MetricsService;
import com.danyeoolgae.service.NotificationService;
import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.entity.SessionPet;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.SessionPetRepository;
import com.danyeoolgae.repository.ZoneRepository;
import com.danyeoolgae.entity.Zone;
import com.danyeoolgae.entity.AnalysisResult;
import com.danyeoolgae.repository.AnalysisResultRepository;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.repository.HouseholdRepository;
import com.danyeoolgae.repository.SessionRepository;
import com.danyeoolgae.entity.SessionStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** 워커 전용 내부 API. 사용자 토큰이 아니라 공유 키(X-Worker-Token)로 인증한다. */
@RestController
@RequestMapping("/api/v1/internal/sessions/{id}")
public class WorkerInternalController {
    static final int MAX_ATTEMPTS = 3;

    private final SessionRepository sessions;
    private final AnalysisResultRepository results;
    private final ObjectMapper om;
    private final MetricsService metrics;
    private final NotificationService notifications;
    private final SessionPetRepository sessionPets;
    private final PetRepository pets;
    private final ZoneRepository zones;
    private final HouseholdRepository households;
    private final byte[] token;

    public WorkerInternalController(SessionRepository sessions, AnalysisResultRepository results, ObjectMapper om, MetricsService metrics,
                                    NotificationService notifications, SessionPetRepository sessionPets, PetRepository pets, ZoneRepository zones, HouseholdRepository households,
                                    @Value("${app.worker.token}") String token) {
        this.sessions = sessions;
        this.results = results;
        this.om = om;
        this.metrics = metrics;
        this.notifications = notifications;
        this.sessionPets = sessionPets;
        this.pets = pets;
        this.zones = zones;
        this.households = households;
        this.token = token.getBytes(StandardCharsets.UTF_8);
    }

    public record ProgressRequest(@NotNull @DecimalMin("0.0") @DecimalMax("1.0") Double progress) {}
    public record ResultRequest(@NotBlank String idempotencyKey, @NotBlank String modelVersion, @NotNull @Min(1) Integer durationSec,
                                JsonNode tracks, JsonNode events, JsonNode placeStats) {}
    public record WorkerZone(String name, JsonNode polygon) {}
    /** 워커가 분석에 쓰는 값. 종은 겹치지 않게 이름순으로 준다. 구역은 등록한 순서이고 좌표는 0~1로 정규화돼 있다. */
    public record StartResponse(Long sessionId, SessionStatus status, int petCount, java.util.List<String> species, java.util.List<WorkerZone> zones) {}
    public record FailureRequest(@NotBlank String reason, @NotNull @Min(1) Integer attempt) {}

    @PostMapping("/analysis-start")
    @Transactional
    public ApiResponse<StartResponse> start(@RequestHeader(value = "X-Worker-Token", required = false) String t,
                                                  @PathVariable Long id) {
        auth(t);
        Session s = find(id);
        if (s.getStatus() != SessionStatus.ANALYZING) {
            if (!s.getStatus().canMoveTo(SessionStatus.ANALYZING)) throw invalidState();
            s.moveTo(SessionStatus.ANALYZING);
            s.setProgress(0.0);
        }
        var petIds = sessionPets.findBySessionIdIn(java.util.List.of(s.getId())).stream().map(SessionPet::getPetId).toList();
        var species = pets.findAllById(petIds).stream().map(Pet::getSpecies).distinct().sorted().toList();
        return ApiResponse.ok(new StartResponse(s.getId(), s.getStatus(), petIds.size(), species,
            zones.findBySceneIdOrderByIdAsc(s.getSceneId()).stream().map(this::toWorkerZone).toList()));
    }

    private WorkerZone toWorkerZone(Zone z) {
        try {
            return new WorkerZone(z.getName(), om.readTree(z.getPolygonJson()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @PutMapping("/progress")
    @Transactional
    public ApiResponse<Void> progress(@RequestHeader(value = "X-Worker-Token", required = false) String t,
                                      @PathVariable Long id, @Valid @RequestBody ProgressRequest r) {
        auth(t);
        find(id).setProgress(r.progress());
        return ApiResponse.ok(null);
    }

    @PostMapping("/analysis-result")
    @Transactional
    public ApiResponse<Map<String, Object>> result(@RequestHeader(value = "X-Worker-Token", required = false) String t,
                                                   @PathVariable Long id, @Valid @RequestBody ResultRequest r) {
        auth(t);
        Session s = find(id);
        if (results.existsByIdempotencyKey(r.idempotencyKey())) {
            return ApiResponse.ok(Map.of("sessionId", s.getId(), "status", s.getStatus(), "duplicate", true));
        }
        if (s.getStatus() != SessionStatus.ANALYZING) throw invalidState();
        results.save(new AnalysisResult(s.getId(), r.idempotencyKey(), r.modelVersion(), payloadOf(r), r.durationSec()));
        s.moveTo(SessionStatus.ANALYZED);
        s.finishAnalysis(r.modelVersion());
        metrics.computeAndStore(s, om.valueToTree(Map.of(
            "tracks", r.tracks() == null ? om.createArrayNode() : r.tracks(),
            "events", r.events() == null ? om.createArrayNode() : r.events(),
            "placeStats", r.placeStats() == null ? om.createArrayNode() : r.placeStats())), r.durationSec());
        notifications.analysisFinished(s.getHouseholdId(), s.getId(), solePet(s), true);
        return ApiResponse.ok(Map.of("sessionId", s.getId(), "status", s.getStatus(), "duplicate", false));
    }

    /** attempt가 MAX_ATTEMPTS에 이르면 FAILED로 두고, 그 전에는 큐가 다시 전달하도록 상태를 유지한다. */
    @PostMapping("/analysis-failure")
    @Transactional
    public ApiResponse<Map<String, Object>> failure(@RequestHeader(value = "X-Worker-Token", required = false) String t,
                                                    @PathVariable Long id, @Valid @RequestBody FailureRequest r) {
        auth(t);
        Session s = find(id);
        if (r.attempt() >= MAX_ATTEMPTS && s.getStatus().canMoveTo(SessionStatus.FAILED)) {
            s.moveTo(SessionStatus.FAILED);
            notifications.analysisFinished(s.getHouseholdId(), s.getId(), solePet(s), false);
        }
        return ApiResponse.ok(Map.of("sessionId", s.getId(), "status", s.getStatus()));
    }

    /** 알림에 붙일 반려동물. 여러 마리 세션은 누구 것인지 정할 수 없어 null. */
    private Long solePet(Session s) {
        var pets = sessionPets.findBySessionIdIn(java.util.List.of(s.getId()));
        return pets.size() == 1 ? pets.get(0).getPetId() : null;
    }

    private String payloadOf(ResultRequest r) {
        try {
            return om.writeValueAsString(Map.of(
                "tracks", r.tracks() == null ? om.createArrayNode() : r.tracks(),
                "events", r.events() == null ? om.createArrayNode() : r.events(),
                "placeStats", r.placeStats() == null ? om.createArrayNode() : r.placeStats()));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void auth(String given) {
        boolean ok = given != null && MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), token);
        if (!ok) throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "내부 API 인증에 실패했습니다.");
    }

    /** 탈퇴했거나 영상을 지운 세션은 없는 것으로 답해, 분석 중이던 워커를 멈춘다. */
    private Session find(Long id) {
        return sessions.findById(id).filter(s -> s.getFilesDeletedAt() == null)
            .filter(s -> households.findById(s.getHouseholdId()).filter(h -> !h.isDeleted()).isPresent())
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "세션을 찾을 수 없습니다."));
    }

    private ApiException invalidState() {
        return new ApiException(HttpStatus.CONFLICT, "INVALID_SESSION_STATE", "현재 세션 상태에서는 할 수 없습니다.");
    }
}
