package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.SessionReportService;
import com.danyeoolgae.service.SuggestionService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** R007 다음 외출 제안과 규칙. */
@RestController
@RequestMapping("/api/v1/pets/{petId}")
public class SuggestionController {
    private final PetRepository pets;
    private final SuggestionService suggestions;
    private final CurrentHousehold household;
    private final Clock clock;

    public SuggestionController(PetRepository pets, SuggestionService suggestions, CurrentHousehold household, Clock clock) {
        this.pets = pets;
        this.suggestions = suggestions;
        this.household = household;
        this.clock = clock;
    }

    public record OutingSuggestion(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"KEEP", "EXTEND", "STEP_BACK"}) String type,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "제안하는 외출 시간(분)") int plannedMinutes,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reason,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "다음 외출에서 해 볼 일. 차례대로") List<String> steps,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String disclaimer) {}

    public record TrainingRuleRequest(@NotNull @Min(1) @Max(10) Integer consecutiveSuccess,
                                      @NotNull @Min(1) @Max(30) Integer increaseMinutes) {}

    public record TrainingRule(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "안정이 몇 번 이어지면 늘릴지") int consecutiveSuccess,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "한 번에 늘리는 시간(분)") int increaseMinutes,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "바꾼 적이 없으면 null") LocalDateTime updatedAt) {}

    @GetMapping("/suggestion")
    public ApiResponse<OutingSuggestion> suggestion(@AuthenticationPrincipal Long userId, @PathVariable Long petId) {
        find(userId, petId);
        SuggestionService.Suggestion s = suggestions.next(petId).orElseThrow(() ->
            new ApiException(HttpStatus.CONFLICT, "LEARNING_PERIOD", "점수가 있는 기록이 3개 쌓이면 제안을 드려요."));
        return ApiResponse.ok(new OutingSuggestion(s.type(), s.minutes(), s.text(), s.steps(), SessionReportService.DISCLAIMER));
    }

    @GetMapping("/training-rule")
    public ApiResponse<TrainingRule> rule(@AuthenticationPrincipal Long userId, @PathVariable Long petId) {
        return ApiResponse.ok(toRule(find(userId, petId)));
    }

    @PutMapping("/training-rule")
    @Transactional
    public ApiResponse<TrainingRule> changeRule(@AuthenticationPrincipal Long userId, @PathVariable Long petId,
                                                @Valid @RequestBody TrainingRuleRequest r) {
        Pet p = find(userId, petId);
        p.changeRule(r.consecutiveSuccess(), r.increaseMinutes(), LocalDateTime.now(clock));
        return ApiResponse.ok(toRule(p));
    }

    private Pet find(Long userId, Long petId) {
        return pets.findByIdAndHouseholdIdAndDeletedAtIsNull(petId, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PET_NOT_FOUND", "반려동물을 찾을 수 없습니다."));
    }

    private static TrainingRule toRule(Pet p) {
        return new TrainingRule(p.getRuleSuccess(), p.getRuleIncreaseMinutes(), p.getRuleUpdatedAt());
    }
}
