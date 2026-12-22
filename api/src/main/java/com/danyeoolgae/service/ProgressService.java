package com.danyeoolgae.service;

import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.repository.SessionMetricsRepository;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import org.springframework.stereotype.Service;

/** 주간·일간 진척 추세 계산. 점수가 있는 세션만 센다. */
@Service
public class ProgressService {
    private final SessionMetricsRepository metrics;

    public ProgressService(SessionMetricsRepository metrics) { this.metrics = metrics; }

    /** weekStart(unit=WEEK)와 date(unit=DAY)는 하나만 있고, 나머지는 필드 자체가 없다. */
    public record ProgressPoint(@JsonInclude(JsonInclude.Include.NON_NULL) LocalDate weekStart,
                                @JsonInclude(JsonInclude.Include.NON_NULL) LocalDate date,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sessions, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer avgAnxietyOnsetSec,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int avgAnxietyIndex, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) double stableRatio) {}

    public List<ProgressPoint> points(Long petId, LocalDate from, LocalDate to, boolean week) {
        TreeMap<LocalDate, List<SessionMetrics>> buckets = new TreeMap<>();
        for (Object[] row : metrics.scored(petId, from.atStartOfDay(), to.plusDays(1).atStartOfDay())) {
            SessionMetrics m = (SessionMetrics) row[0];
            LocalDate day = ((java.time.LocalDateTime) row[1]).toLocalDate();
            LocalDate key = week ? day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) : day;
            buckets.computeIfAbsent(key, k -> new ArrayList<>()).add(m);
        }
        List<ProgressPoint> points = new ArrayList<>();
        buckets.forEach((start, list) -> points.add(new ProgressPoint(
            week ? start : null,
            week ? null : start,
            list.size(),
            list.stream().map(SessionMetrics::getAnxietyOnsetSec).filter(Objects::nonNull)
                .mapToInt(Integer::intValue).average().stream().mapToObj(d -> (int) Math.round(d)).findFirst().orElse(null),
            (int) Math.round(list.stream().mapToInt(SessionMetrics::getAnxietyIndex).average().orElse(0)),
            Math.round(100.0 * list.stream().filter(m -> "STABLE".equals(m.getGrade())).count() / list.size()) / 100.0)));
        return points;
    }
}
