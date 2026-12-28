package com.danyeoolgae.service;

import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.entity.SessionPet;
import com.danyeoolgae.entity.SessionStatus;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.repository.SessionPetRepository;
import com.danyeoolgae.repository.SessionRepository;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.danyeoolgae.service.analysis.HabitScorer;
import com.danyeoolgae.service.analysis.MetricsCalculator;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** R009 외출 하나의 리포트를 만든다. 보호자 화면과 공유 링크가 같은 값을 쓴다. */
@Service
public class SessionReportService {
    public static final String DISCLAIMER = "기록과 참고 자료이며 전문가 상담을 권고합니다";

    private final SessionRepository sessions;
    private final SessionPetRepository sessionPets;
    private final PetRepository pets;
    private final SessionMetricsRepository metrics;
    private final MetricsService metricsService;
    private final SuggestionService suggestions;
    private final ObjectMapper om;

    public SessionReportService(SessionRepository sessions, SessionMetricsRepository metrics, MetricsService metricsService,
                                SuggestionService suggestions, ObjectMapper om, SessionPetRepository sessionPets, PetRepository pets) {
        this.sessionPets = sessionPets;
        this.pets = pets;
        this.sessions = sessions;
        this.metrics = metrics;
        this.metricsService = metricsService;
        this.suggestions = suggestions;
        this.om = om;
    }

    public record SessionReport(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"STABLE", "MILD", "ANXIOUS", "UNKNOWN"}) String grade, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyIndex, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean learning,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReportCharts charts, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Comparison comparison, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Recommendation> recommendations,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String disclaimer) {}
    public record ReportCharts(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<MetricBar> metrics, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ZoneStay> zoneStay,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "지정한 구역 밖에 있었거나 화면에 안 보인 시간(초). 판단 불가면 null") Integer otherSec,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "영상 길이(초)") int durationSec,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "아이가 화면에 보인 시간(초). 예전 기록은 null") Integer visibleSec) {}
    public record MetricBar(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"calmDelay", "onsetEarliness", "doorZoneRatio", "pacingScore", "restRatio", "hiddenRatio", "activity", "groomingRatio"},
                                description = "강아지는 앞의 네 개, 고양이는 뒤의 네 개. 고양이가 화면에 절반도 보이지 않았으면 목록이 비어 있다") String name, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) double value,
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
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String text,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "다음 외출에서 해 볼 일. 차례대로") List<String> steps) {}

    public record Loaded(Session session, SessionMetrics metrics) {}

    /** 볼 수 있는 기록 하나. petId가 없으면 지표가 있는 아이 중 petId가 가장 작은 아이. */
    public Loaded load(Long householdId, Long id, Long petId) {
        Session s = sessions.findByIdAndHouseholdId(id, householdId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "세션을 찾을 수 없습니다."));
        if (s.getStatus() != SessionStatus.ANALYZED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_SESSION_STATE", "분석이 끝난 세션만 볼 수 있습니다.");
        }
        List<Long> petIds = sessionPets.findBySessionIdIn(List.of(id)).stream().map(SessionPet::getPetId).toList();
        if (petId != null && !petIds.contains(petId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "이 세션의 반려동물이 아닙니다.");
        }
        SessionMetrics m = metrics.findBySessionId(id).stream()
            .filter(x -> petId == null || x.getPetId().equals(petId))
            .min(Comparator.comparing(SessionMetrics::getPetId))
            .orElseThrow(() -> petIds.size() > 1
                ? new ApiException(HttpStatus.CONFLICT, "PETS_NOT_ASSIGNED", "어느 아이인지 먼저 지정해 주세요.")
                : new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "지표를 찾을 수 없습니다."));
        return new Loaded(s, m);
    }

    /** AI에게 보낼 값. */
    public NarrativeService.Facts facts(Session session, SessionMetrics m) {
        SessionReport r = of(session, m);
        Comparison c = r.comparison();
        Map<String, String> changes = new LinkedHashMap<>();
        c.changes().forEach(z -> changes.put(z.zone(), z.note()));
        return new NarrativeService.Facts(pets.findById(m.getPetId()).map(Pet::getName).orElseThrow(), metricsService.zoneStay(m),
            c.previous() == null ? null : c.previous().anxietyIndex(), c.anxietyIndexDelta(), changes, r.recommendations().get(0).text());
    }

    public SessionReport of(Session session, SessionMetrics m) {
        List<SessionMetrics> prev = metrics.earlier(m.getPetId(), session.getStartedAt(), session.getId());
        Map<String, Integer> stay = metricsService.zoneStay(m);
        List<ZoneStay> zoneStay = new ArrayList<>();
        stay.forEach((zone, sec) -> zoneStay.add(new ZoneStay(zone, sec)));
        return new SessionReport(session.getId(), m.getPetId(), m.getGrade(), m.getAnxietyIndex(), m.isLearning(),
            new ReportCharts(metricBars(m), zoneStay, otherSec(m, stay), m.getDurationSec(), m.getVisibleSec()),
            comparison(m, stay, prev.isEmpty() ? null : prev.get(0)), List.of(suggestion(session, m)), DISCLAIMER);
    }

    public Recommendation suggestion(Session session, SessionMetrics m) {
        SuggestionService.Suggestion s = suggestions.after(m, session.getStartedAt());
        return new Recommendation(s.type(), s.minutes(), s.text(), s.steps());
    }

    /** 구역이 겹치면 합이 영상 길이를 넘을 수 있어 0 밑으로 내려가지 않게 한다. */
    private static Integer otherSec(SessionMetrics m, Map<String, Integer> stay) {
        if ("UNKNOWN".equals(m.getGrade())) return null;
        return Math.max(0, m.getDurationSec() - stay.values().stream().mapToInt(Integer::intValue).sum());
    }

    private List<MetricBar> metricBars(SessionMetrics m) {
        Map<String, Map<String, Double>> base = baseline(m);
        List<MetricBar> bars = new ArrayList<>();
        if (isCat(m)) {
            var habits = metricsService.habits(m);
            if (habits != null) HabitScorer.values(habits).forEach((name, value) -> bars.add(bar(name, value, base)));
            return bars;
        }
        bars.add(bar("calmDelay", m.toFeatures(Map.of()).calmDelay(), base));
        bars.add(bar("onsetEarliness", m.toFeatures(Map.of()).onsetEarliness(), base));
        bars.add(bar("doorZoneRatio", m.getDoorZoneRatio(), base));
        bars.add(bar("pacingScore", m.getPacingScore(), base));
        return bars;
    }

    public boolean isCat(SessionMetrics m) {
        return MetricsCalculator.CAT.equals(pets.findById(m.getPetId()).map(Pet::getSpecies).orElse(null));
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
}
