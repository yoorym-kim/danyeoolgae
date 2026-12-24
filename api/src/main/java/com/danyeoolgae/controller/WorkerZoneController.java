package com.danyeoolgae.controller;

import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.ZoneService.ZoneIn;
import com.danyeoolgae.service.ZoneSuggestionService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.web.bind.annotation.*;

/** Z001 워커가 화면을 받아 가고 찾은 구역을 돌려주는 내부 API. 끝났거나 지운 요청은 404. */
@RestController
@RequestMapping("/api/v1/internal/zone-suggestions/{id}")
public class WorkerZoneController {
    private final ZoneSuggestionService suggestions;
    private final WorkerToken token;

    public WorkerZoneController(ZoneSuggestionService suggestions, WorkerToken token) {
        this.suggestions = suggestions;
        this.token = token;
    }

    /** imageUrl은 1시간 동안 열린다. 워커 계정에 저장소 권한을 더 주지 않으려고 주소로 준다. */
    public record ZoneImage(Long suggestionId, String imageUrl) {}
    public record FoundZones(@NotNull @Valid List<ZoneIn> zones) {}

    @GetMapping
    public ApiResponse<ZoneImage> image(@RequestHeader(value = "X-Worker-Token", required = false) String t, @PathVariable Long id) {
        token.check(t);
        return ApiResponse.ok(new ZoneImage(id, suggestions.imageUrl(id)));
    }

    @PostMapping("/result")
    public ApiResponse<Void> result(@RequestHeader(value = "X-Worker-Token", required = false) String t, @PathVariable Long id,
                                    @Valid @RequestBody FoundZones r) {
        token.check(t);
        suggestions.finish(id, r.zones());
        return ApiResponse.ok(null);
    }

    @PostMapping("/failure")
    public ApiResponse<Void> failure(@RequestHeader(value = "X-Worker-Token", required = false) String t, @PathVariable Long id) {
        token.check(t);
        suggestions.finish(id, null);
        return ApiResponse.ok(null);
    }
}
