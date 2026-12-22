package com.danyeoolgae.controller;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.TrackService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** P004 개체 지정. */
@RestController
@RequestMapping("/api/v1/sessions/{id}/tracks")
public class TrackController {
    private final TrackService tracks;
    private final CurrentHousehold household;

    public TrackController(TrackService tracks, CurrentHousehold household) {
        this.tracks = tracks;
        this.household = household;
    }

    public record TrackPet(@NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Integer trackId,
                           @Schema(nullable = true, description = "null이면 그 트랙을 무시") Long petId) {}
    public record AssignTracks(@NotNull @Valid List<@NotNull TrackPet> assignments) {}

    @GetMapping
    public ApiResponse<List<TrackService.Track>> list(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        return ApiResponse.ok(tracks.tracks(household.idOf(userId), id));
    }

    /** 세션 전체 지정을 교체한다. 여러 번 보내도 결과가 같다. */
    @PutMapping("/pets")
    public ApiResponse<List<TrackService.Track>> assign(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                        @Valid @RequestBody AssignTracks r) {
        Map<Integer, Long> requested = new HashMap<>();
        for (TrackPet a : r.assignments()) {
            if (requested.containsKey(a.trackId())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "같은 트랙이 두 번 있습니다.");
            }
            requested.put(a.trackId(), a.petId());
        }
        return ApiResponse.ok(tracks.assign(household.idOf(userId), id, requested));
    }
}
