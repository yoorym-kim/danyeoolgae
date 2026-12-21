package com.danyeoolgae.controller;

import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.service.MetricsService;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.repository.SessionRepository;
import com.danyeoolgae.entity.SessionStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** R001 세션 요약, R009 세션 리포트. */
@RestController
@RequestMapping("/api/v1/sessions/{id}")
public class ReportController {
    static final String DISCLAIMER = "기록과 참고 자료이며 전문가 상담을 권고합니다";
    static final int CONSECUTIVE_STABLE = 3;   // 제안값. 전문가 확인 후 확정
    static final int INCREASE_MINUTES = 5;

    private final SessionRepository sessions;
    private final SessionMetricsRepository metrics;
    private final MetricsService metricsService;
    private final CurrentHousehold household;
    private final ObjectMapper om;

    public ReportController(SessionRepository sessions, SessionMetricsRepository metrics, MetricsService metricsService,
                            CurrentHousehold household, ObjectMapper om) {
        this.sessions = sessions;
        this.metrics = metrics;
        this.metricsService = metricsService;
        this.household = household;
        this.om = om;
    }

    @GetMapping("/summary")
    public ApiResponse<Map<String, Object>> summary(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        SessionMetrics m = load(userId, id).metrics;
        Map<String, Object> met = new LinkedHashMap<>();
        met.put("calmAfterSec", m.getCalmAfterSec());
        met.put("anxietyOnsetSec", m.getAnxietyOnsetSec());
        met.put("doorZoneRatio", m.getDoorZoneRatio());
        met.put("pacingScore", m.getPacingScore());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessionId", id);
        out.put("grade", m.getGrade());
        out.put("learning", m.isLearning());
        out.put("metrics", met);
        out.put("anxietyIndex", m.getAnxietyIndex());
        out.put("suggestion", Map.of("type", suggestion(m, streak(m), null).get("type")));
        return ApiResponse.ok(out);
    }

    @GetMapping("/report")
    public ApiResponse<Map<String, Object>> report(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        Loaded l = load(userId, id);
        SessionMetrics m = l.metrics;
        List<SessionMetrics> prev = metrics.findByPetIdAndSessionIdLessThanAndAnxietyIndexNotNullOrderBySessionIdDesc(m.getPetId(), id);

        Map<String, Integer> stay = metricsService.zoneStay(m);
        List<Map<String, Object>> zoneStay = new ArrayList<>();
        stay.forEach((zone, sec) -> zoneStay.add(Map.of("zone", zone, "seconds", sec)));

        Map<String, Object> charts = new LinkedHashMap<>();
        charts.put("metrics", metricBars(m));
        charts.put("zoneStay", zoneStay);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessionId", id);
        out.put("grade", m.getGrade());
        out.put("anxietyIndex", m.getAnxietyIndex());
        out.put("learning", m.isLearning());
        out.put("charts", charts);
        out.put("comparison", comparison(m, stay, prev.isEmpty() ? null : prev.get(0)));
        out.put("recommendations", List.of(suggestion(m, streak(m), l.session)));
        out.put("disclaimer", DISCLAIMER);
        return ApiResponse.ok(out);
    }

    private List<Map<String, Object>> metricBars(SessionMetrics m) {
        Map<String, Map<String, Double>> base = baseline(m);
        List<Map<String, Object>> bars = new ArrayList<>();
        bars.add(bar("calmDelay", m.toFeatures(Map.of()).calmDelay(), base));
        bars.add(bar("onsetEarliness", m.toFeatures(Map.of()).onsetEarliness(), base));
        bars.add(bar("doorZoneRatio", m.getDoorZoneRatio(), base));
        bars.add(bar("pacingScore", m.getPacingScore(), base));
        return bars;
    }

    private Map<String, Object> bar(String name, double value, Map<String, Map<String, Double>> base) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("name", name);
        b.put("value", value);
        b.put("baseline", base == null ? null : base.get(name).get("mean"));
        return b;
    }

    private Map<String, Map<String, Double>> baseline(SessionMetrics m) {
        if (m.getBaselineJson() == null) return null;
        try {
            return om.readValue(m.getBaselineJson(), new TypeReference<Map<String, Map<String, Double>>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Object> comparison(SessionMetrics m, Map<String, Integer> stay, SessionMetrics prev) {
        Map<String, Object> c = new LinkedHashMap<>();
        if (prev == null) {
            c.put("previousSessionId", null);
            c.put("anxietyIndexDelta", null);
            c.put("changes", List.of());
            return c;
        }
        c.put("previousSessionId", prev.getSessionId());
        c.put("anxietyIndexDelta", m.getAnxietyIndex() == null ? null : m.getAnxietyIndex() - prev.getAnxietyIndex());
        Map<String, Integer> before = metricsService.zoneStay(prev);
        List<Map<String, String>> changes = new ArrayList<>();
        for (Map.Entry<String, Integer> e : stay.entrySet()) {
            int was = before.getOrDefault(e.getKey(), 0), now = e.getValue();
            if (Math.abs(now - was) >= 60 && Math.abs(now - was) >= 0.3 * Math.max(was, 1)) {
                changes.add(Map.of("zone", e.getKey(), "note", now > was ? "체류 시간 증가" : "체류 시간 감소"));
            }
        }
        c.put("changes", changes);
        return c;
    }

    /** 이번 세션을 포함해 안정 등급이 연속된 횟수. */
    private int streak(SessionMetrics m) {
        if (!"STABLE".equals(m.getGrade())) return 0;
        int n = 1;
        for (SessionMetrics p : metrics.findByPetIdAndSessionIdLessThanAndAnxietyIndexNotNullOrderBySessionIdDesc(m.getPetId(), m.getSessionId())) {
            if (!"STABLE".equals(p.getGrade())) break;
            n++;
        }
        return n;
    }

    /** 다음 외출 제안(3-4 규칙): 안정 연속이면 소폭 늘리기, 불안이면 직전 단계로, 그 외는 같은 길이 유지. */
    private Map<String, Object> suggestion(SessionMetrics m, int stableStreak, Session session) {
        Map<String, Object> s = new LinkedHashMap<>();
        int minutes = Math.max(1, m.getDurationSec() / 60);
        if ("ANXIOUS".equals(m.getGrade())) {
            s.put("type", "STEP_BACK");
            s.put("text", "불안 신호가 컸어요. 직전 단계의 외출 시간으로 돌아가 보세요.");
        } else if (stableStreak >= CONSECUTIVE_STABLE) {
            s.put("type", "EXTEND");
            s.put("plannedMinutes", minutes + INCREASE_MINUTES);
            s.put("text", "안정 상태가 " + stableStreak + "회 이어졌습니다. 외출 시간을 조금 늘려볼 수 있어요.");
        } else if ("UNKNOWN".equals(m.getGrade())) {
            s.put("type", "NONE");
            s.put("text", "행동이 충분히 인식되지 않아 제안을 드리기 어려워요. 영상의 각도와 밝기를 확인해 주세요.");
        } else {
            s.put("type", "KEEP");
            s.put("text", "같은 길이로 한 번 더 해 보세요.");
        }
        return s;
    }

    private record Loaded(Session session, SessionMetrics metrics) {}

    private Loaded load(Long userId, Long id) {
        Session s = sessions.findByIdAndHouseholdId(id, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "세션을 찾을 수 없습니다."));
        if (s.getStatus() != SessionStatus.ANALYZED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_SESSION_STATE", "분석이 끝난 세션만 볼 수 있습니다.");
        }
        SessionMetrics m = metrics.findBySessionId(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "지표를 찾을 수 없습니다."));
        return new Loaded(s, m);
    }
}
