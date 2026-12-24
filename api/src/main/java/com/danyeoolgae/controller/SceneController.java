package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Scene;
import com.danyeoolgae.entity.Zone;
import com.danyeoolgae.repository.SceneRepository;
import com.danyeoolgae.repository.ZoneRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.ZoneService;
import com.danyeoolgae.service.ZoneService.ZoneIn;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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

    public SceneController(SceneRepository scenes, ZoneRepository zones, CurrentHousehold household, ZoneService zoneService) {
        this.scenes = scenes;
        this.zones = zones;
        this.household = household;
        this.zoneService = zoneService;
    }

    public record CreateScene(@NotBlank @Size(max = 20) String name) {}
    public record SceneDto(Long sceneId, String name) {}
    public record SceneItem(Long sceneId, String name, long zoneCount) {}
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
            .map(s -> new SceneItem(s.getId(), s.getName(), zones.countBySceneId(s.getId()))).toList());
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

    private ZoneOut toOut(Zone z) {
        return new ZoneOut(z.getId(), z.getName(), z.getOrigin(), zoneService.polygon(z));
    }

    private Scene find(Long userId, Long id) {
        return scenes.findByIdAndHouseholdId(id, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SCENE_NOT_FOUND", "장면을 찾을 수 없습니다."));
    }
}
