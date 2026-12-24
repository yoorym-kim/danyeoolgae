package com.danyeoolgae.controller;

import com.danyeoolgae.service.ProgressService;
import com.danyeoolgae.service.ViewLogService;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.repository.PetRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** R006 주간·일간 진척 추세, Z004 자주 있는 장소, N006 영상을 본 횟수. */
@RestController
@RequestMapping("/api/v1/pets/{petId}")
public class ProgressController {
    private final PetRepository pets;
    private final ProgressService progress;
    private final CurrentHousehold household;
    private final ViewLogService views;

    public ProgressController(PetRepository pets, ProgressService progress, CurrentHousehold household, ViewLogService views) {
        this.views = views;
        this.pets = pets;
        this.progress = progress;
        this.household = household;
    }

    public record Progress(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ProgressService.ProgressPoint> points) {}

    public record Places(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "오래 머문 순서") List<ProgressService.Place> places) {}

    public record Views(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "본 구간만, 날짜 순서") List<ViewLogService.ViewPoint> points) {}

    @GetMapping("/progress")
    public ApiResponse<Progress> get(@AuthenticationPrincipal Long userId, @PathVariable Long petId,
                                                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                @RequestParam(defaultValue = "WEEK") String unit) {
        check(userId, petId, from, to, unit);
        return ApiResponse.ok(new Progress(progress.points(petId, from, to, unit.equals("WEEK"))));
    }

    @GetMapping("/places")
    public ApiResponse<Places> places(@AuthenticationPrincipal Long userId, @PathVariable Long petId,
                                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                      @RequestParam(defaultValue = "WEEK") String unit) {
        check(userId, petId, from, to, unit);
        return ApiResponse.ok(new Places(progress.places(petId, from, to, unit.equals("WEEK"))));
    }

    @GetMapping("/views")
    public ApiResponse<Views> views(@AuthenticationPrincipal Long userId, @PathVariable Long petId,
                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                    @RequestParam(defaultValue = "WEEK") String unit) {
        check(userId, petId, from, to, unit);
        return ApiResponse.ok(new Views(views.points(petId, from, to, unit.equals("WEEK"))));
    }

    private void check(Long userId, Long petId, LocalDate from, LocalDate to, String unit) {
        pets.findByIdAndHouseholdId(petId, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PET_NOT_FOUND", "반려동물을 찾을 수 없습니다."));
        if (to.isBefore(from) || !List.of("WEEK", "DAY").contains(unit)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RANGE", "기간 또는 단위가 올바르지 않습니다.");
        }
    }
}
