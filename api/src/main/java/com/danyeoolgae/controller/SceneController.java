package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Scene;
import com.danyeoolgae.entity.Zone;
import com.danyeoolgae.repository.SceneRepository;
import com.danyeoolgae.repository.ZoneRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.ImageStore;
import com.danyeoolgae.service.ZoneService;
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

    public SceneController(SceneRepository scenes, ZoneRepository zones, CurrentHousehold household, ZoneService zoneService, ImageStore images) {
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
