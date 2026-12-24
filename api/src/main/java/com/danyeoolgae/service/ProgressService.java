package com.danyeoolgae.service;

import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.repository.SessionMetricsRepository;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.springframework.stereotype.Service;

/** 주간·일간 진척 추세 계산. 점수가 있는 세션만 센다. */
@Service
public class ProgressService {
    private final SessionMetricsRepository metrics;
    private final MetricsService metricsService;

    public ProgressService(SessionMetricsRepository metrics, MetricsService metricsService) {
        this.metrics = metrics;
        this.metricsService = metricsService;
    }

    /** weekStart(unit=WEEK)와 date(unit=DAY)는 하나만 있고, 나머지는 필드 자체가 없다. */
    public record ProgressPoint(@JsonInclude(JsonInclude.Include.NON_NULL) LocalDate weekStart,
                                @JsonInclude(JsonInclude.Include.NON_NULL) LocalDate date,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sessions, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer avgAnxietyOnsetSec,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int avgAnxietyIndex, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) double stableRatio) {}

    /** 한 구간에서 구역에 머문 시간. date는 unit=WEEK이면 그 주의 월요일. */
    public record PlacePoint(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate date,
                             @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int seconds,
                             @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "그 구간의 영상 길이 합에서 차지한 비율 0~1") double ratio) {}
    public record Place(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String zone,
                        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int seconds,
                        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "기간 전체의 영상 길이 합에서 차지한 비율 0~1") double ratio,
                        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "기록이 있는 구간만. 머물지 않은 구간은 0초") List<PlacePoint> points) {}

    /** Z004 구역마다 머문 시간을 오래 머문 순서로. 이름이 같으면 같은 구역으로 본다. 한 번도 머물지 않은 구역은 뺀다. */
    public List<Place> places(Long petId, LocalDate from, LocalDate to, boolean week) {
        TreeMap<LocalDate, Integer> length = new TreeMap<>();
        Map<String, Map<LocalDate, Integer>> stay = new TreeMap<>();
        buckets(petId, from, to, week).forEach((date, list) -> list.forEach(m -> {
            length.merge(date, m.getDurationSec(), Integer::sum);
            metricsService.zoneStay(m).forEach((zone, sec) -> stay.computeIfAbsent(zone, z -> new TreeMap<>()).merge(date, sec, Integer::sum));
        }));
        int total = length.values().stream().mapToInt(Integer::intValue).sum();
        List<Place> places = new ArrayList<>();
        stay.forEach((zone, byDate) -> {
            int seconds = byDate.values().stream().mapToInt(Integer::intValue).sum();
            if (seconds == 0) return;
            List<PlacePoint> points = new ArrayList<>();
            length.forEach((date, sec) -> points.add(new PlacePoint(date, byDate.getOrDefault(date, 0), ratio(byDate.getOrDefault(date, 0), sec))));
            places.add(new Place(zone, seconds, ratio(seconds, total), points));
        });
        places.sort(Comparator.comparingInt(Place::seconds).reversed());
        return places;
    }

    private static double ratio(int part, int whole) { return whole == 0 ? 0 : Math.round(100.0 * part / whole) / 100.0; }

    private TreeMap<LocalDate, List<SessionMetrics>> buckets(Long petId, LocalDate from, LocalDate to, boolean week) {
        TreeMap<LocalDate, List<SessionMetrics>> buckets = new TreeMap<>();
        for (Object[] row : metrics.scored(petId, from.atStartOfDay(), to.plusDays(1).atStartOfDay())) {
            SessionMetrics m = (SessionMetrics) row[0];
            LocalDate day = ((java.time.LocalDateTime) row[1]).toLocalDate();
            LocalDate key = week ? day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) : day;
            buckets.computeIfAbsent(key, k -> new ArrayList<>()).add(m);
        }
        return buckets;
    }

    public List<ProgressPoint> points(Long petId, LocalDate from, LocalDate to, boolean week) {
        List<ProgressPoint> points = new ArrayList<>();
        buckets(petId, from, to, week).forEach((start, list) -> points.add(new ProgressPoint(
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
