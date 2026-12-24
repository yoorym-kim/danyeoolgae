package com.danyeoolgae.controller;

import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.repository.SessionCorrectionRepository;
import com.danyeoolgae.service.ChatService;
import com.danyeoolgae.service.CorrectionService;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.SessionReportService;
import com.danyeoolgae.service.analysis.Corrections;
import com.danyeoolgae.service.analysis.Corrections.Correction;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** R009 분석 결과 고치기와 AI 대화. AI는 고칠 구간을 제안만 하고, 보호자가 확인하면 서버가 다시 계산한다. */
@RestController
@RequestMapping("/api/v1/sessions/{id}")
public class CorrectionController {
    private final SessionCorrectionRepository corrections;
    private final CorrectionService service;
    private final ChatService chat;
    private final SessionReportService reports;
    private final CurrentHousehold household;

    public CorrectionController(SessionCorrectionRepository corrections, CorrectionService service, ChatService chat,
                                SessionReportService reports, CurrentHousehold household) {
        this.corrections = corrections;
        this.service = service;
        this.chat = chat;
        this.reports = reports;
        this.household = household;
    }

    public record SessionCorrections(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Correction> items,
                                     @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "영상 길이(초)") int durationSec,
                                     @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "AI와 대화할 수 있다") boolean chatAvailable) {}
    public record CorrectionsRequest(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull @Size(max = Corrections.MAX) @Valid List<@NotNull Correction> items) {}
    public record ChatTurn(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull ChatService.Role role,
                           @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank @Size(max = 1000) String text) {}
    public record ChatRequest(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank @Size(max = 300) String message,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "지난 대화. 오래된 순") @NotNull @Size(max = 6) @Valid List<@NotNull ChatTurn> history) {}

    @GetMapping("/corrections")
    public ApiResponse<SessionCorrections> list(@AuthenticationPrincipal Long userId, @PathVariable Long id, @RequestParam(required = false) Long petId) {
        var m = reports.load(household.idOf(userId), id, petId).metrics();
        return ApiResponse.ok(new SessionCorrections(corrections.of(id, m.getPetId()), m.getDurationSec(), chat.available(m)));
    }

    /** 전체 교체. 비우면 원래 결과로 돌아간다. */
    @PutMapping("/corrections")
    public ApiResponse<CorrectionService.Applied> replace(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                          @RequestParam(required = false) Long petId, @Valid @RequestBody CorrectionsRequest r) {
        return ApiResponse.ok(service.replace(household.idOf(userId), id, petId, r.items()));
    }

    /** 고칠 구간을 제안받는다. 저장하지 않는다. */
    @PostMapping("/chat")
    public ApiResponse<ChatService.Answer> chat(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                @RequestParam(required = false) Long petId, @Valid @RequestBody ChatRequest r) {
        var l = reports.load(household.idOf(userId), id, petId);
        return ApiResponse.ok(chat.answer(l.session(), l.metrics(), r.message(),
            r.history().stream().map(t -> new ChatService.Turn(t.role(), t.text())).toList()));
    }
}
