package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Scene;
import com.danyeoolgae.entity.Zone;
import com.danyeoolgae.repository.SceneRepository;
import com.danyeoolgae.repository.ZoneRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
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
    private final ObjectMapper om;

    public SceneController(SceneRepository scenes, ZoneRepository zones, CurrentHousehold household, ObjectMapper om) {
        this.scenes = scenes;
        this.zones = zones;
        this.household = household;
        this.om = om;
    }

    public record CreateScene(@NotBlank @Size(max = 20) String name) {}
    public record SceneDto(Long sceneId, String name) {}
    public record SceneItem(Long sceneId, String name, long zoneCount) {}
    public record ZoneIn(@NotBlank @Size(max = 10) String name, @NotNull List<List<Double>> polygon, String origin) {}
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
        for (ZoneIn z : r.zones()) validate(z);
        zones.deleteBySceneId(s.getId());
        zones.flush();
        for (ZoneIn z : r.zones()) {
            String origin = "AUTO".equals(z.origin()) ? "AUTO" : "MANUAL";
            try {
                zones.save(new Zone(s.getId(), z.name(), origin, om.writeValueAsString(z.polygon())));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
        }
        return ApiResponse.ok(java.util.Map.of("sceneId", s.getId(), "zoneCount", r.zones().size()));
    }

    private void validate(ZoneIn z) {
        List<List<Double>> p = z.polygon();
        boolean ok = p.size() >= 3 && p.size() <= 8 && p.stream().allMatch(pt ->
            pt != null && pt.size() == 2 && pt.stream().allMatch(v -> v != null && v >= 0 && v <= 1));
        if (!ok) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_POLYGON", "구역은 점 3~8개, 좌표는 0~1이어야 합니다.");
    }

    private ZoneOut toOut(Zone z) {
        try {
            return new ZoneOut(z.getId(), z.getName(), z.getOrigin(),
                om.readValue(z.getPolygonJson(), new TypeReference<List<List<Double>>>() {}));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Scene find(Long userId, Long id) {
        return scenes.findByIdAndHouseholdId(id, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SCENE_NOT_FOUND", "장면을 찾을 수 없습니다."));
    }
}
