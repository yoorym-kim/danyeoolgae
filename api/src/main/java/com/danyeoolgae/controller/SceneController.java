package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Scene;
import com.danyeoolgae.entity.Zone;
import com.danyeoolgae.entity.ZoneSuggestion;
import com.danyeoolgae.repository.SceneRepository;
import com.danyeoolgae.repository.ZoneRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.ImageStore;
import com.danyeoolgae.service.ZoneService;
import com.danyeoolgae.service.ZoneSuggestionService;
import com.danyeoolgae.service.ZoneService.ZoneIn;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/scenes")
public class SceneController {
    private final SceneRepository scenes;
    private final ZoneRepository zones;
    private final CurrentHousehold household;
    private final ZoneService zoneService;
    private final ImageStore images;
    private final ZoneSuggestionService suggestions;

    public SceneController(SceneRepository scenes, ZoneRepository zones, CurrentHousehold household, ZoneService zoneService, ImageStore images,
                           ZoneSuggestionService suggestions) {
        this.suggestions = suggestions;
        this.images = images;
        this.scenes = scenes;
        this.zones = zones;
        this.household = household;
        this.zoneService = zoneService;
    }

    public record CreateScene(@NotBlank @Size(max = 20) String name) {}
    public record SceneDto(Long sceneId, String name) {}
    public record SceneItem(Long sceneId, String name, long zoneCount,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "구역을 그릴 때 쓴 화면(1시간 유효). 없으면 null") String imageUrl) {}
    public record PutZones(@NotNull @Valid List<ZoneIn> zones) {}
    public record ZoneOut(Long zoneId, String name, String origin, List<List<Double>> polygon) {}

    public record SuggestedZones(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long suggestionId,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ZoneSuggestion.Status status,
                                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "찾은 구역. 겹치면 작은 것이 앞에 온다. 끝나기 전이거나 찾은 것이 없으면 비어 있다") List<ZoneIn> zones) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<SceneDto> create(@AuthenticationPrincipal Long userId, @Valid @RequestBody CreateScene r) {
        Scene s = scenes.save(new Scene(household.idOf(userId), r.name()));
        return ApiResponse.ok(new SceneDto(s.getId(), s.getName()));
    }

    @GetMapping
    public ApiResponse<List<SceneItem>> list(@AuthenticationPrincipal Long userId) {
        return ApiResponse.ok(scenes.findByHouseholdIdOrderByIdAsc(household.idOf(userId)).stream()
            .map(this::toItem).toList());
    }

    @GetMapping("/{id}/zones")
    public ApiResponse<List<ZoneOut>> getZones(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        Scene s = find(userId, id);
        return ApiResponse.ok(zones.findBySceneIdOrderByIdAsc(s.getId()).stream().map(this::toOut).toList());
    }

    /** 구역 전체 교체. 점 3~8개, 좌표는 0~1로 정규화. */
    @PutMapping("/{id}/zones")
    @Transactional
    public ApiResponse<java.util.Map<String, Object>> putZones(@AuthenticationPrincipal Long userId,
                                                              @PathVariable Long id, @Valid @RequestBody PutZones r) {
        Scene s = find(userId, id);
        zoneService.replace(s.getId(), r.zones());
        return ApiResponse.ok(java.util.Map.of("sceneId", s.getId(), "zoneCount", r.zones().size()));
    }

    /** V001 구역을 그린 화면. 본문이 사진 파일 그대로다. 다시 올리면 바뀐다. */
    @PutMapping(value = "/{id}/image", consumes = {"image/jpeg", "image/png", "image/webp"})
    public ApiResponse<SceneItem> putImage(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                           @Parameter(hidden = true) HttpServletRequest request) throws IOException {
        return ApiResponse.ok(changeImage(find(userId, id), images.save(prefix(id), request.getInputStream())));
    }

    @DeleteMapping("/{id}/image")
    public ApiResponse<SceneItem> deleteImage(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        return ApiResponse.ok(changeImage(find(userId, id), null));
    }

    /** Z001 화면에서 침대, 소파 같은 물건을 찾아 구역으로 제안한다. 본문은 사진 파일 그대로이고, 비우면 장면에 저장된 화면을 쓴다. */
    @PostMapping("/{id}/zone-suggestions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<SuggestedZones> suggest(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                               @Parameter(hidden = true) HttpServletRequest request) throws IOException {
        return ApiResponse.ok(toOut(suggestions.request(find(userId, id), request.getInputStream())));
    }

    /** 끝날 때까지 다시 물어본다. 한 시간이 지나면 지워져 404. */
    @GetMapping("/{id}/zone-suggestions/{suggestionId}")
    public ApiResponse<SuggestedZones> suggestion(@AuthenticationPrincipal Long userId, @PathVariable Long id, @PathVariable Long suggestionId) {
        return ApiResponse.ok(toOut(suggestions.get(find(userId, id).getId(), suggestionId)));
    }

    private SuggestedZones toOut(ZoneSuggestion s) { return new SuggestedZones(s.getId(), s.getStatus(), suggestions.found(s)); }

    private SceneItem changeImage(Scene s, String key) {
        String old = s.getImageKey();
        s.setImageKey(key);
        scenes.save(s);
        images.remove(old);
        return toItem(s);
    }

    private static String prefix(Long sceneId) { return "scenes/" + sceneId + "/"; }

    private SceneItem toItem(Scene s) {
        return new SceneItem(s.getId(), s.getName(), zones.countBySceneId(s.getId()), images.url(prefix(s.getId()), s.getImageKey()));
    }

    private ZoneOut toOut(Zone z) {
        return new ZoneOut(z.getId(), z.getName(), z.getOrigin(), zoneService.polygon(z));
    }

    private Scene find(Long userId, Long id) {
        return scenes.findByIdAndHouseholdId(id, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SCENE_NOT_FOUND", "장면을 찾을 수 없습니다."));
    }
}
