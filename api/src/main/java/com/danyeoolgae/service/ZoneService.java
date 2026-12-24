package com.danyeoolgae.service;

import com.danyeoolgae.entity.Zone;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.repository.ZoneRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** V001 구역 검사와 저장. 장면에는 다음에 다시 쓸 구역을, 외출에는 그 영상 화면에 맞춘 구역을 둔다. */
@Service
public class ZoneService {
    public record ZoneIn(@NotBlank @Size(max = 10) String name, @NotNull List<List<Double>> polygon, String origin) {}

    private final ZoneRepository zones;
    private final ObjectMapper om;

    public ZoneService(ZoneRepository zones, ObjectMapper om) {
        this.zones = zones;
        this.om = om;
    }

    /** 장면의 구역 전체 교체. 점 3~8개, 좌표는 0~1로 정규화. 트랜잭션 안에서 부른다. */
    public void replace(Long sceneId, List<ZoneIn> next) {
        next.forEach(ZoneService::validate);
        zones.deleteBySceneId(sceneId);
        zones.flush();
        for (ZoneIn z : next) zones.save(new Zone(sceneId, z.name(), origin(z), json(z.polygon())));
    }

    /** 외출에 남길 값. */
    public String snapshot(List<ZoneIn> list) {
        list.forEach(ZoneService::validate);
        return json(list.stream().map(z -> new ZoneIn(z.name(), z.polygon(), origin(z))).toList());
    }

    /** 외출에 남긴 구역. 남긴 것이 없으면 비어 있다. */
    public List<ZoneIn> of(String snapshot) {
        return snapshot == null ? List.of() : read(snapshot, new TypeReference<>() {});
    }

    /** 분석에 쓸 구역. 외출에 정한 것이 없으면(예전 기록) 장면의 구역을 쓴다. */
    public List<ZoneIn> forAnalysis(String snapshot, Long sceneId) {
        if (snapshot != null) return of(snapshot);
        return zones.findBySceneIdOrderByIdAsc(sceneId).stream().map(z -> new ZoneIn(z.getName(), polygon(z), z.getOrigin())).toList();
    }

    public List<List<Double>> polygon(Zone z) {
        return read(z.getPolygonJson(), new TypeReference<>() {});
    }

    private static String origin(ZoneIn z) {
        return "AUTO".equals(z.origin()) ? "AUTO" : "MANUAL";
    }

    private static void validate(ZoneIn z) {
        List<List<Double>> p = z.polygon();
        boolean ok = p.size() >= 3 && p.size() <= 8 && p.stream().allMatch(pt ->
            pt != null && pt.size() == 2 && pt.stream().allMatch(v -> v != null && v >= 0 && v <= 1));
        if (!ok) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_POLYGON", "구역은 점 3~8개, 좌표는 0~1이어야 합니다.");
    }

    private String json(Object value) {
        try {
            return om.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T read(String json, TypeReference<T> type) {
        try {
            return om.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
