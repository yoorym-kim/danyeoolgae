package com.danyeoolgae.service;

import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.repository.SessionMetricsRepository;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.springframework.stereotype.Service;

/** 주간·일간 진척 추세 계산. 점수가 있는 세션만 센다. */
@Service
public class ProgressService {
    private final SessionMetricsRepository metrics;

    public ProgressService(SessionMetricsRepository metrics) { this.metrics = metrics; }

    public List<Map<String, Object>> points(Long petId, LocalDate from, LocalDate to, boolean week) {
        TreeMap<LocalDate, List<SessionMetrics>> buckets = new TreeMap<>();
        for (Object[] row : metrics.scored(petId, from.atStartOfDay(), to.plusDays(1).atStartOfDay())) {
            SessionMetrics m = (SessionMetrics) row[0];
            LocalDate day = ((java.time.LocalDateTime) row[1]).toLocalDate();
            LocalDate key = week ? day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) : day;
            buckets.computeIfAbsent(key, k -> new ArrayList<>()).add(m);
        }
        List<Map<String, Object>> points = new ArrayList<>();
        buckets.forEach((start, list) -> {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put(week ? "weekStart" : "date", start);
            p.put("sessions", list.size());
            p.put("avgAnxietyOnsetSec", list.stream().map(SessionMetrics::getAnxietyOnsetSec).filter(Objects::nonNull)
                .mapToInt(Integer::intValue).average().stream().mapToObj(d -> (int) Math.round(d)).findFirst().orElse(null));
            p.put("avgAnxietyIndex", (int) Math.round(list.stream().mapToInt(SessionMetrics::getAnxietyIndex).average().orElse(0)));
            p.put("stableRatio", Math.round(100.0 * list.stream().filter(m -> "STABLE".equals(m.getGrade())).count() / list.size()) / 100.0);
            points.add(p);
        });
        return points;
    }
}
