package com.danyeoolgae.controller;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.repository.SessionRepository;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.ViewLogService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** N006 영상 열람 기록. 화면이 영상을 재생할 때 부른다. */
@RestController
@RequestMapping("/api/v1/view-logs")
public class ViewLogController {
    private final SessionRepository sessions;
    private final CurrentHousehold household;
    private final ViewLogService views;

    public ViewLogController(SessionRepository sessions, CurrentHousehold household, ViewLogService views) {
        this.sessions = sessions;
        this.household = household;
        this.views = views;
    }

    /** 클립과 실시간 영상이 생기면 더한다. */
    public enum Target { SESSION }
    public record ViewLogRequest(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull Target targetType,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull Long targetId) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Void> record(@AuthenticationPrincipal Long userId, @Valid @RequestBody ViewLogRequest r) {
        sessions.findByIdAndHouseholdId(r.targetId(), household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "세션을 찾을 수 없습니다."));
        views.record(userId, r.targetId());
        return ApiResponse.ok(null);
    }
}
