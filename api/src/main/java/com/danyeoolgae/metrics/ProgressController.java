package com.danyeoolgae.metrics;

import com.danyeoolgae.common.ApiException;
import com.danyeoolgae.common.ApiResponse;
import com.danyeoolgae.household.CurrentHousehold;
import com.danyeoolgae.pet.PetRepository;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** R006 주간·일간 진척 추세. 점수가 있는 세션만 센다(UNKNOWN 제외). */
@RestController
@RequestMapping("/api/v1/pets/{petId}/progress")
public class ProgressController {
    private final PetRepository pets;
    private final SessionMetricsRepository metrics;
    private final CurrentHousehold household;

    public ProgressController(PetRepository pets, SessionMetricsRepository metrics, CurrentHousehold household) {
        this.pets = pets;
        this.metrics = metrics;
        this.household = household;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> progress(@AuthenticationPrincipal Long userId, @PathVariable Long petId,
                                                     @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                     @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                     @RequestParam(defaultValue = "WEEK") String unit) {
        pets.findByIdAndHouseholdId(petId, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PET_NOT_FOUND", "반려동물을 찾을 수 없습니다."));
        if (to.isBefore(from) || !List.of("WEEK", "DAY").contains(unit)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RANGE", "기간 또는 단위가 올바르지 않습니다.");
        }
        boolean week = unit.equals("WEEK");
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
            p.put("avgAnxietyOnsetSec", list.stream().map(SessionMetrics::getAnxietyOnsetSec).filter(java.util.Objects::nonNull)
                .mapToInt(Integer::intValue).average().stream().mapToObj(d -> (int) Math.round(d)).findFirst().orElse(null));
            p.put("avgAnxietyIndex", (int) Math.round(list.stream().mapToInt(SessionMetrics::getAnxietyIndex).average().orElse(0)));
            p.put("stableRatio", Math.round(100.0 * list.stream().filter(m -> "STABLE".equals(m.getGrade())).count() / list.size()) / 100.0);
            points.add(p);
        });
        return ApiResponse.ok(Map.of("points", points));
    }
}
