package com.danyeoolgae.controller;

import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.entity.SessionPet;
import com.danyeoolgae.repository.SessionPetRepository;
import com.danyeoolgae.service.EvidenceService;
import com.danyeoolgae.service.MetricsService;
import com.danyeoolgae.service.NarrativeService;
import com.danyeoolgae.service.SuggestionService;
import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.repository.PetRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.repository.SessionRepository;
import com.danyeoolgae.entity.SessionStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.ArrayList;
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
    static final String DISCLAIMER = "기록과 참고 자료이며 전문가 상담을 권고합니다";

    private final SessionRepository sessions;
    private final SessionPetRepository sessionPets;
    private final SessionMetricsRepository metrics;
    private final MetricsService metricsService;
    private final CurrentHousehold household;
    private final ObjectMapper om;
    private final EvidenceService evidenceService;
    private final NarrativeService narratives;
    private final PetRepository pets;
    private final SuggestionService suggestions;

    public ReportController(SessionRepository sessions, SessionMetricsRepository metrics, MetricsService metricsService,
                            CurrentHousehold household, ObjectMapper om, SessionPetRepository sessionPets,
                            EvidenceService evidenceService, NarrativeService narratives, PetRepository pets, SuggestionService suggestions) {
        this.suggestions = suggestions;
        this.narratives = narratives;
        this.pets = pets;
        this.evidenceService = evidenceService;
        this.sessionPets = sessionPets;
        this.sessions = sessions;
        this.metrics = metrics;
        this.metricsService = metricsService;
        this.household = household;
        this.om = om;
    }

    public record SessionSummary(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"STABLE", "MILD", "ANXIOUS", "UNKNOWN"}) String grade, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean learning,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SummaryMetrics metrics, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyIndex, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SuggestionType suggestion) {}
    public record SummaryMetrics(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer calmAfterSec, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyOnsetSec,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Double doorZoneRatio, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Double pacingScore) {}
    public record SuggestionType(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"KEEP", "EXTEND", "STEP_BACK", "NONE"}) String type) {}
    public record SessionReport(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"STABLE", "MILD", "ANXIOUS", "UNKNOWN"}) String grade, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyIndex, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean learning,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReportCharts charts, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Comparison comparison, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Recommendation> recommendations,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String disclaimer) {}
    public record ReportCharts(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<MetricBar> metrics, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ZoneStay> zoneStay,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "지정한 구역 밖에 있었거나 화면에 안 보인 시간(초). 판단 불가면 null") Integer otherSec,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "영상 길이(초)") int durationSec,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "아이가 화면에 보인 시간(초). 예전 기록은 null") Integer visibleSec) {}
    public record MetricBar(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"calmDelay", "onsetEarliness", "doorZoneRatio", "pacingScore"}) String name, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) double value,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Double baseline) {}
    public record ZoneStay(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String zone, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int seconds) {}
    public record Comparison(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Long previousSessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyIndexDelta, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ZoneChange> changes,
                             @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) PreviousSession previous) {}
    /** 바로 앞 외출의 요약. startedAt은 한국 시각, 시간대 없음. */
    public record PreviousSession(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDateTime startedAt, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"STABLE", "MILD", "ANXIOUS", "UNKNOWN"}) String grade,
                                  @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int anxietyIndex, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int durationSec, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer calmAfterSec,
                                  @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyOnsetSec) {}
    public record ZoneChange(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String zone, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"체류 시간 증가", "체류 시간 감소"}) String note) {}
    /** 제안하는 외출 시간. 제안할 수 없으면(NONE) plannedMinutes 필드 자체가 없다. */
    public record Recommendation(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"KEEP", "EXTEND", "STEP_BACK", "NONE"}) String type, @JsonInclude(JsonInclude.Include.NON_NULL) Integer plannedMinutes,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String text) {}

    @GetMapping("/summary")
    public ApiResponse<SessionSummary> summary(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                               @RequestParam(required = false) Long petId) {
        Loaded l = load(userId, id, petId);
        SessionMetrics m = l.metrics;
        SummaryMetrics met = new SummaryMetrics(m.getCalmAfterSec(), m.getAnxietyOnsetSec(), m.getDoorZoneRatio(), m.getPacingScore());
        return ApiResponse.ok(new SessionSummary(id, m.getPetId(), m.getGrade(), m.isLearning(), met, m.getAnxietyIndex(),
            new SuggestionType(suggestion(l).type())));
    }

    @GetMapping("/report")
    public ApiResponse<SessionReport> report(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                             @RequestParam(required = false) Long petId) {
        Loaded l = load(userId, id, petId);
        SessionMetrics m = l.metrics;
        List<SessionMetrics> prev = metrics.earlier(m.getPetId(), l.session.getStartedAt(), id);

        Map<String, Integer> stay = metricsService.zoneStay(m);
        List<ZoneStay> zoneStay = new ArrayList<>();
        stay.forEach((zone, sec) -> zoneStay.add(new ZoneStay(zone, sec)));

        return ApiResponse.ok(new SessionReport(id, m.getPetId(), m.getGrade(), m.getAnxietyIndex(), m.isLearning(),
            new ReportCharts(metricBars(m), zoneStay, otherSec(m, stay), m.getDurationSec(), m.getVisibleSec()), comparison(m, stay, prev.isEmpty() ? null : prev.get(0)),
            List.of(suggestion(l)), DISCLAIMER));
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
        List<SessionMetrics> prev = metrics.earlier(m.getPetId(), l.session.getStartedAt(), id);
        Map<String, Integer> stay = metricsService.zoneStay(m);
        Comparison c = comparison(m, stay, prev.isEmpty() ? null : prev.get(0));
        Map<String, String> changes = new LinkedHashMap<>();
        c.changes().forEach(z -> changes.put(z.zone(), z.note()));
        String text = narratives.create(m, l.session.getHouseholdId(), new NarrativeService.Facts(
            pets.findById(m.getPetId()).map(Pet::getName).orElseThrow(), stay,
            c.previous() == null ? null : c.previous().anxietyIndex(), c.anxietyIndexDelta(), changes,
            suggestion(l).text()));
        return ApiResponse.ok(new SessionNarrative(true, text));
    }

    /** 구역이 겹치면 합이 영상 길이를 넘을 수 있어 0 밑으로 내려가지 않게 한다. */
    private static Integer otherSec(SessionMetrics m, Map<String, Integer> stay) {
        if ("UNKNOWN".equals(m.getGrade())) return null;
        return Math.max(0, m.getDurationSec() - stay.values().stream().mapToInt(Integer::intValue).sum());
    }

    private List<MetricBar> metricBars(SessionMetrics m) {
        Map<String, Map<String, Double>> base = baseline(m);
        List<MetricBar> bars = new ArrayList<>();
        bars.add(bar("calmDelay", m.toFeatures(Map.of()).calmDelay(), base));
        bars.add(bar("onsetEarliness", m.toFeatures(Map.of()).onsetEarliness(), base));
        bars.add(bar("doorZoneRatio", m.getDoorZoneRatio(), base));
        bars.add(bar("pacingScore", m.getPacingScore(), base));
        return bars;
    }

    private MetricBar bar(String name, double value, Map<String, Map<String, Double>> base) {
        return new MetricBar(name, value, base == null ? null : base.get(name).get("mean"));
    }

    private Map<String, Map<String, Double>> baseline(SessionMetrics m) {
        if (m.getBaselineJson() == null) return null;
        try {
            return om.readValue(m.getBaselineJson(), new TypeReference<Map<String, Map<String, Double>>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Comparison comparison(SessionMetrics m, Map<String, Integer> stay, SessionMetrics prev) {
        if (prev == null) return new Comparison(null, null, List.of(), null);
        Integer delta = m.getAnxietyIndex() == null ? null : m.getAnxietyIndex() - prev.getAnxietyIndex();
        Map<String, Integer> before = metricsService.zoneStay(prev);
        List<ZoneChange> changes = new ArrayList<>();
        for (Map.Entry<String, Integer> e : stay.entrySet()) {
            int was = before.getOrDefault(e.getKey(), 0), now = e.getValue();
            if (Math.abs(now - was) >= 60 && Math.abs(now - was) >= 0.3 * Math.max(was, 1)) {
                changes.add(new ZoneChange(e.getKey(), now > was ? "체류 시간 증가" : "체류 시간 감소"));
            }
        }
        Session previousSession = sessions.findById(prev.getSessionId()).orElseThrow();
        return new Comparison(prev.getSessionId(), delta, changes, new PreviousSession(prev.getSessionId(), previousSession.getStartedAt(),
            prev.getGrade(), prev.getAnxietyIndex(), prev.getDurationSec(), prev.getCalmAfterSec(), prev.getAnxietyOnsetSec()));
    }

    private Recommendation suggestion(Loaded l) {
        SuggestionService.Suggestion s = suggestions.after(l.metrics, l.session.getStartedAt());
        return new Recommendation(s.type(), s.minutes(), s.text());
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
