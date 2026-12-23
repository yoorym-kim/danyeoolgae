package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.MetricsService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.springframework.data.domain.Limit;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 프로필 카드에 보여 줄 최근 외출 요약. 점수가 있는 기록만 센다. */
@RestController
@RequestMapping("/api/v1/pets/insights")
public class PetInsightController {
    static final int RECENT = 10; // 제안값

    private final PetRepository pets;
    private final SessionMetricsRepository metrics;
    private final MetricsService metricsService;
    private final CurrentHousehold household;

    public PetInsightController(PetRepository pets, SessionMetricsRepository metrics, MetricsService metricsService, CurrentHousehold household) {
        this.pets = pets;
        this.metrics = metrics;
        this.metricsService = metricsService;
        this.household = household;
    }

    public record PetInsight(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "요약에 쓴 최근 기록 수(최대 10). 기록이 없으면 0이고 나머지는 null") int sessions,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "안정 등급이었던 비율 0~1") Double stableRatio,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "진정한 기록만 모은 평균 시각(초)") Integer avgCalmAfterSec,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "가장 오래 머문 구역") String favoriteZone) {}

    @GetMapping
    public ApiResponse<List<PetInsight>> list(@AuthenticationPrincipal Long userId) {
        return ApiResponse.ok(pets.findByHouseholdIdAndDeletedAtIsNullOrderByIdAsc(household.idOf(userId)).stream().map(this::of).toList());
    }

    private PetInsight of(Pet pet) {
        List<SessionMetrics> recent = metrics.latest(pet.getId(), Limit.of(RECENT));
        if (recent.isEmpty()) return new PetInsight(pet.getId(), 0, null, null, null);
        Map<String, Integer> stay = new TreeMap<>();
        recent.forEach(m -> metricsService.zoneStay(m).forEach((zone, sec) -> stay.merge(zone, sec, Integer::sum)));
        var calm = recent.stream().map(SessionMetrics::getCalmAfterSec).filter(Objects::nonNull).mapToInt(Integer::intValue).average();
        return new PetInsight(pet.getId(), recent.size(),
            Math.round(100.0 * recent.stream().filter(m -> "STABLE".equals(m.getGrade())).count() / recent.size()) / 100.0,
            calm.isPresent() ? (int) Math.round(calm.getAsDouble()) : null,
            stay.entrySet().stream().filter(z -> z.getValue() > 0).max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null));
    }
}
