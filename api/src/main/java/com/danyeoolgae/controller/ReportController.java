package com.danyeoolgae.controller;

import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.service.EvidenceService;
import com.danyeoolgae.service.NarrativeService;
import com.danyeoolgae.service.SessionReportService;

import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import io.swagger.v3.oas.annotations.media.Schema;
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
    private final CurrentHousehold household;
    private final EvidenceService evidenceService;
    private final NarrativeService narratives;
    private final SessionReportService reports;

    public ReportController(CurrentHousehold household, EvidenceService evidenceService, NarrativeService narratives, SessionReportService reports) {
        this.household = household;
        this.evidenceService = evidenceService;
        this.narratives = narratives;
        this.reports = reports;
    }

    public record SessionSummary(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"STABLE", "MILD", "ANXIOUS", "UNKNOWN"}) String grade, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean learning,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SummaryMetrics metrics, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyIndex, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SuggestionType suggestion) {}
    public record SummaryMetrics(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer calmAfterSec, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyOnsetSec,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Double doorZoneRatio, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Double pacingScore) {}
    public record SuggestionType(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"KEEP", "EXTEND", "STEP_BACK", "NONE"}) String type) {}
    @GetMapping("/summary")
    public ApiResponse<SessionSummary> summary(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                               @RequestParam(required = false) Long petId) {
        SessionReportService.Loaded l = load(userId, id, petId);
        SessionMetrics m = l.metrics();
        SummaryMetrics met = new SummaryMetrics(m.getCalmAfterSec(), m.getAnxietyOnsetSec(), m.getDoorZoneRatio(), m.getPacingScore());
        return ApiResponse.ok(new SessionSummary(id, m.getPetId(), m.getGrade(), m.isLearning(), met, m.getAnxietyIndex(),
            new SuggestionType(reports.suggestion(l.session(), m).type())));
    }

    @GetMapping("/report")
    public ApiResponse<SessionReportService.SessionReport> report(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                             @RequestParam(required = false) Long petId) {
        SessionReportService.Loaded l = load(userId, id, petId);
        return ApiResponse.ok(reports.of(l.session(), l.metrics()));
    }

    /** R009 결과가 나온 영상 구간. */
    @GetMapping("/evidence")
    public ApiResponse<EvidenceService.SessionEvidence> evidence(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                                 @RequestParam(required = false) Long petId) {
        SessionReportService.Loaded l = load(userId, id, petId);
        return ApiResponse.ok(evidenceService.of(l.session(), l.metrics()));
    }

    /** R009 주요 장면 전체. 리포트에는 일부만 보여 준다. */
    @GetMapping("/scenes")
    public ApiResponse<EvidenceService.SessionScenes> scenes(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                             @RequestParam(required = false) Long petId) {
        SessionReportService.Loaded l = load(userId, id, petId);
        return ApiResponse.ok(evidenceService.scenes(l.session(), l.metrics()));
    }

    /** available이 false면 새로 만들 수 없다(기능이 꺼졌거나 행동을 인식하지 못한 기록). text는 만들기 전에 null. */
    public record SessionNarrative(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean available,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String text) {}

    /** R009 저장해 둔 쉬운 설명. 새로 만들지 않는다. */
    @GetMapping("/narrative")
    public ApiResponse<SessionNarrative> narrative(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                   @RequestParam(required = false) Long petId) {
        SessionMetrics m = load(userId, id, petId).metrics();
        return ApiResponse.ok(new SessionNarrative(narratives.available(m), m.getNarrative()));
    }

    /** R009 보호자가 누를 때 쉬운 설명을 만든다. 이미 있으면 그대로 돌려준다. */
    @PostMapping("/narrative")
    public ApiResponse<SessionNarrative> createNarrative(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                         @RequestParam(required = false) Long petId) {
        SessionReportService.Loaded l = load(userId, id, petId);
        SessionMetrics m = l.metrics();
        String text = narratives.create(m, l.session().getHouseholdId(), reports.facts(l.session(), m));
        return ApiResponse.ok(new SessionNarrative(true, text));
    }

    private SessionReportService.Loaded load(Long userId, Long id, Long petId) { return reports.load(household.idOf(userId), id, petId); }
}
