package com.danyeoolgae.service;

import com.danyeoolgae.config.TimeConfig;
import com.danyeoolgae.entity.OutboxEvent;
import com.danyeoolgae.entity.Scene;
import com.danyeoolgae.entity.ZoneSuggestion;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.repository.HouseholdRepository;
import com.danyeoolgae.repository.OutboxRepository;
import com.danyeoolgae.repository.SceneRepository;
import com.danyeoolgae.repository.ZoneSuggestionRepository;
import com.danyeoolgae.service.ZoneService.ZoneIn;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Z001 구역 제안. 화면을 분석 워커에 보내고, 찾은 구역을 보호자가 확인하도록 돌려준다. 저장은 보호자가 한다. */
@Service
public class ZoneSuggestionService {
    static final int PER_HOUSEHOLD = 20, TOTAL = 300;
    static final int MAX_ZONES = 8;

    private final ZoneSuggestionRepository suggestions;
    private final SceneRepository scenes;
    private final HouseholdRepository households;
    private final OutboxRepository outbox;
    private final ZoneService zones;
    private final ImageStore images;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final DailyLimit limit;

    public ZoneSuggestionService(ZoneSuggestionRepository suggestions, SceneRepository scenes, HouseholdRepository households,
                                 OutboxRepository outbox, ZoneService zones, ImageStore images, TransactionTemplate tx, Clock clock) {
        this.suggestions = suggestions;
        this.scenes = scenes;
        this.households = households;
        this.outbox = outbox;
        this.zones = zones;
        this.images = images;
        this.tx = tx;
        this.clock = clock;
        this.limit = new DailyLimit(PER_HOUSEHOLD, TOTAL, clock);
    }

    /** 본문이 비어 있으면 장면에 저장된 화면을 쓴다. */
    public ZoneSuggestion request(Scene scene, InputStream body) throws IOException {
        var in = new BufferedInputStream(body);
        in.mark(1);
        boolean stored = in.read() < 0;
        in.reset();
        if (stored && scene.getImageKey() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "SCENE_IMAGE_REQUIRED", "구역을 찾을 화면이 없습니다.");
        }
        if (!limit.take(scene.getHouseholdId())) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "SUGGESTION_LIMIT", "오늘은 더 찾을 수 없습니다. 직접 그려 주세요.");
        }
        String key = stored ? scene.getImageKey() : images.save(ownPrefix(scene.getId()), in);
        return tx.execute(t -> {
            var s = suggestions.save(new ZoneSuggestion(scene.getId(), key, LocalDateTime.now(clock.withZone(TimeConfig.KOREA))));
            outbox.save(OutboxEvent.zonesRequested(s));
            return s;
        });
    }

    public ZoneSuggestion get(Long sceneId, Long id) {
        return suggestions.findByIdAndSceneId(id, sceneId).orElseThrow(ZoneSuggestionService::notFound);
    }

    public List<ZoneIn> found(ZoneSuggestion s) { return zones.of(s.getZonesJson()); }

    /** 워커가 받을 화면 주소. 이미 끝났거나 지운 요청이면 404로 답해 워커가 넘어가게 한다. */
    public String imageUrl(Long id) {
        var s = pending(id);
        return images.url("scenes/" + s.getSceneId() + "/", s.getImageKey());
    }

    /** 같은 결과가 두 번 와도 처음 것만 쓴다. */
    @Transactional
    public void finish(Long id, List<ZoneIn> found) {
        var s = pending(id);
        if (found == null) s.fail();
        else s.done(zones.snapshot(found.stream().limit(MAX_ZONES).map(z -> new ZoneIn(z.name(), z.polygon(), "AUTO")).toList()));
        removeOwnImage(s.getSceneId(), s.getImageKey());
    }

    private void removeOwnImage(Long sceneId, String key) {
        if (isOwn(sceneId, key)) images.remove(key);
    }

    private ZoneSuggestion pending(Long id) {
        return suggestions.findById(id).filter(s -> s.getStatus() == ZoneSuggestion.Status.PENDING)
            .filter(s -> scenes.findById(s.getSceneId()).flatMap(c -> households.findById(c.getHouseholdId())).filter(h -> !h.isDeleted()).isPresent())
            .orElseThrow(ZoneSuggestionService::notFound);
    }

    /** 제안에만 쓰는 화면. 장면에 저장한 화면과 달리 다 쓰면 지운다. */
    private static String ownPrefix(Long sceneId) { return "scenes/" + sceneId + "/suggest/"; }

    static boolean isOwn(Long sceneId, String key) { return key.startsWith(ownPrefix(sceneId)); }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "SUGGESTION_NOT_FOUND", "구역 제안을 찾을 수 없습니다.");
    }
}
