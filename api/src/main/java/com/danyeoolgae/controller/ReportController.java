package com.danyeoolgae.controller;

import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.entity.SessionPet;
import com.danyeoolgae.repository.SessionPetRepository;
import com.danyeoolgae.service.EvidenceService;
import com.danyeoolgae.service.MetricsService;
import com.danyeoolgae.service.NarrativeService;
import com.danyeoolgae.service.SessionReportService;
import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.repository.PetRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.repository.SessionRepository;
import com.danyeoolgae.entity.SessionStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Comparator;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** R001 세션 요약, R009 세션 리포트. */
@RestController
@RequestMapping("/api/v1/sessions/{id}")
public class ReportController {
    private final SessionRepository sessions;
    private final SessionPetRepository sessionPets;
    private final SessionMetricsRepository metrics;
    private final MetricsService metricsService;
    private final CurrentHousehold household;
    private final EvidenceService evidenceService;
    private final NarrativeService narratives;
    private final PetRepository pets;
    private final SessionReportService reports;

    public ReportController(SessionRepository sessions, SessionMetricsRepository metrics, MetricsService metricsService,
                            CurrentHousehold household, SessionPetRepository sessionPets,
                            EvidenceService evidenceService, NarrativeService narratives, PetRepository pets, SessionReportService reports) {
        this.reports = reports;
        this.narratives = narratives;
        this.pets = pets;
        this.evidenceService = evidenceService;
        this.sessionPets = sessionPets;
        this.sessions = sessions;
        this.metrics = metrics;
        this.metricsService = metricsService;
        this.household = household;
    }

    public record SessionSummary(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"STABLE", "MILD", "ANXIOUS", "UNKNOWN"}) String grade, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean learning,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SummaryMetrics metrics, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyIndex, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SuggestionType suggestion) {}
    public record SummaryMetrics(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer calmAfterSec, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyOnsetSec,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Double doorZoneRatio, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Double pacingScore) {}
    public record SuggestionType(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"KEEP", "EXTEND", "STEP_BACK", "NONE"}) String type) {}
    @GetMapping("/summary")
    public ApiResponse<SessionSummary> summary(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                               @RequestParam(required = false) Long petId) {
        Loaded l = load(userId, id, petId);
        SessionMetrics m = l.metrics;
        SummaryMetrics met = new SummaryMetrics(m.getCalmAfterSec(), m.getAnxietyOnsetSec(), m.getDoorZoneRatio(), m.getPacingScore());
        return ApiResponse.ok(new SessionSummary(id, m.getPetId(), m.getGrade(), m.isLearning(), met, m.getAnxietyIndex(),
            new SuggestionType(reports.suggestion(l.session, m).type())));
    }

    @GetMapping("/report")
    public ApiResponse<SessionReportService.SessionReport> report(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                             @RequestParam(required = false) Long petId) {
        Loaded l = load(userId, id, petId);
        return ApiResponse.ok(reports.of(l.session, l.metrics));
    }

    /** R009 결과가 나온 영상 구간. */
    @GetMapping("/evidence")
    public ApiResponse<EvidenceService.SessionEvidence> evidence(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                                 @RequestParam(required = false) Long petId) {
        Loaded l = load(userId, id, petId);
        boolean multi = sessionPets.findBySessionIdIn(List.of(id)).size() > 1;
        return ApiResponse.ok(evidenceService.of(l.session, l.metrics.getPetId(), multi));
    }

    /** available이 false면 새로 만들 수 없다(기능이 꺼졌거나 행동을 인식하지 못한 기록). text는 만들기 전에 null. */
    public record SessionNarrative(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean available,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String text) {}

    /** R009 저장해 둔 쉬운 설명. 새로 만들지 않는다. */
    @GetMapping("/narrative")
    public ApiResponse<SessionNarrative> narrative(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                   @RequestParam(required = false) Long petId) {
        SessionMetrics m = load(userId, id, petId).metrics;
        return ApiResponse.ok(new SessionNarrative(narratives.available(m), m.getNarrative()));
    }

    /** R009 보호자가 누를 때 쉬운 설명을 만든다. 이미 있으면 그대로 돌려준다. */
    @PostMapping("/narrative")
    public ApiResponse<SessionNarrative> createNarrative(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                         @RequestParam(required = false) Long petId) {
        Loaded l = load(userId, id, petId);
        SessionMetrics m = l.metrics;
        SessionReportService.SessionReport r = reports.of(l.session, m);
        SessionReportService.Comparison c = r.comparison();
        Map<String, String> changes = new LinkedHashMap<>();
        c.changes().forEach(z -> changes.put(z.zone(), z.note()));
        String text = narratives.create(m, l.session.getHouseholdId(), new NarrativeService.Facts(
            pets.findById(m.getPetId()).map(Pet::getName).orElseThrow(), metricsService.zoneStay(m),
            c.previous() == null ? null : c.previous().anxietyIndex(), c.anxietyIndexDelta(), changes,
            r.recommendations().get(0).text()));
        return ApiResponse.ok(new SessionNarrative(true, text));
    }

    private record Loaded(Session session, SessionMetrics metrics) {}

    /** petId가 없으면 지표가 있는 아이 중 petId가 가장 작은 아이. */
    private Loaded load(Long userId, Long id, Long petId) {
        Session s = sessions.findByIdAndHouseholdId(id, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "세션을 찾을 수 없습니다."));
        if (s.getStatus() != SessionStatus.ANALYZED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_SESSION_STATE", "분석이 끝난 세션만 볼 수 있습니다.");
        }
        List<Long> pets = sessionPets.findBySessionIdIn(List.of(id)).stream().map(SessionPet::getPetId).toList();
        if (petId != null && !pets.contains(petId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "이 세션의 반려동물이 아닙니다.");
        }
        SessionMetrics m = metrics.findBySessionId(id).stream()
            .filter(x -> petId == null || x.getPetId().equals(petId))
            .min(Comparator.comparing(SessionMetrics::getPetId))
            .orElseThrow(() -> pets.size() > 1
                ? new ApiException(HttpStatus.CONFLICT, "PETS_NOT_ASSIGNED", "어느 아이인지 먼저 지정해 주세요.")
                : new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "지표를 찾을 수 없습니다."));
        return new Loaded(s, m);
    }
}
