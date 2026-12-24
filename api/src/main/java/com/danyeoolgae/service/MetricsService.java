package com.danyeoolgae.service;

import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.service.analysis.AnxietyScorer;

import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.service.analysis.Features;
import com.danyeoolgae.service.analysis.MetricsCalculator;
import com.danyeoolgae.service.analysis.Tracks;

import com.danyeoolgae.service.NotificationService;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.repository.SessionPetRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class MetricsService {
    /** 이 표준편차 이상 벗어나면 이탈 알림(제안값). */
    static final double DEVIATION_Z = 2.0;

    private final SessionMetricsRepository repo;
    private final SessionPetRepository sessionPets;
    private final ObjectMapper om;
    private final NotificationService notifications;

    public MetricsService(SessionMetricsRepository repo, SessionPetRepository sessionPets, ObjectMapper om,
                          NotificationService notifications) {
        this.notifications = notifications;
        this.repo = repo;
        this.sessionPets = sessionPets;
        this.om = om;
    }

    /**
     * 분석 결과를 받은 트랜잭션 안에서 호출한다. 여러 마리 세션은 누구 기록인지 알 수 없으므로
     * 계산하지 않고, 보호자가 지정하면 {@link #compute}로 아이별로 계산한다.
     * 트랙이 하나도 없으면 지정할 것이 없으므로 아이마다 점수 없는 UNKNOWN 행을 저장한다.
     */
    public void computeAndStore(Session session, JsonNode result, int durationSec) {
        var pets = sessionPets.findBySessionIdIn(List.of(session.getId()));
        if (pets.size() == 1) {
            compute(session, pets.get(0).getPetId(), result, durationSec);
        } else if (Tracks.summarize(result).isEmpty()) {
            JsonNode nothing = Tracks.merge(result, Set.of());
            pets.forEach(p -> compute(session, p.getPetId(), nothing, durationSec));
        }
    }

    /** 한 아이의 결과(트랙 하나로 합친 것)로 지표를 저장한다. 이미 있으면 건너뛴다. */
    public void compute(Session session, Long petId, JsonNode result, int durationSec) {
        if (repo.existsBySessionIdAndPetId(session.getId(), petId)) return;
        Features f = MetricsCalculator.compute(result, durationSec);
        int visible = MetricsCalculator.visibleSec(result, durationSec);
        String zoneJson = json(f.zoneStaySec());
        if (!MetricsCalculator.hasData(result)) {
            // 행동이 하나도 인식되지 않으면 점수를 꾸며내지 않는다
            repo.save(new SessionMetrics(session.getId(), petId, f, visible, null, "UNKNOWN", false, null, zoneJson));
            return;
        }
        List<SessionMetrics> prev = repo.earlier(petId, session.getStartedAt(), session.getId());
        AnxietyScorer.Baseline baseline = AnxietyScorer.baselineOf(prev.stream().map(m -> m.toFeatures(Map.of())).toList());
        boolean learning = baseline == null;
        AnxietyScorer.Score score = AnxietyScorer.score(f, learning ? AnxietyScorer.GENERAL : baseline);
        repo.save(new SessionMetrics(session.getId(), petId, f, visible, score.index(), score.grade(), learning,
            learning ? null : json(AnxietyScorer.asMap(baseline)), zoneJson));
        if (!learning) {
            // 학습 기간에는 이탈 알림을 보내지 않는다. 가장 크게 벗어난 지표가 기준 이상일 때만 알린다.
            AnxietyScorer.zScores(f, baseline).entrySet().stream().max(Map.Entry.comparingByValue())
                .filter(e -> e.getValue() >= DEVIATION_Z)
                .ifPresent(e -> notifications.baselineDeviation(session.getHouseholdId(), session.getId(), petId, e.getKey(), e.getValue()));
        }
    }

    /**
     * 외출 하나의 시작 시각을 before에서 after로 옮긴 뒤에 부른다. 그 사이에 이 아이의 다른 외출이 있으면 순서가 바뀐 것이므로,
     * 앞선 시각부터 차례로 점수를 다시 매긴다. 지표 자체는 영상에서 나온 값이라 그대로다.
     */
    public boolean reordered(SessionMetrics moved, LocalDateTime before, LocalDateTime after) {
        if (moved.getAnxietyIndex() == null) return false;
        LocalDateTime from = before.isBefore(after) ? before : after, to = before.isBefore(after) ? after : before;
        List<SessionMetrics> all = repo.scoredFrom(moved.getPetId(), from);
        if (repo.countBetween(moved.getPetId(), moved.getSessionId(), from, to) == 0) return false;
        List<Features> past = new ArrayList<>();
        repo.earlierThan(moved.getPetId(), from).forEach(m -> past.add(m.toFeatures(Map.of())));
        for (SessionMetrics m : all) {
            Features f = m.toFeatures(Map.of());
            AnxietyScorer.Baseline baseline = AnxietyScorer.baselineOf(past);
            AnxietyScorer.Score score = AnxietyScorer.score(f, baseline == null ? AnxietyScorer.GENERAL : baseline);
            m.rescore(score.index(), score.grade(), baseline == null, baseline == null ? null : json(AnxietyScorer.asMap(baseline)));
            past.add(0, f); // earlier()와 같이 최신순
        }
        return true;
    }

    public Map<String, Integer> zoneStay(SessionMetrics m) {
        try {
            return om.readValue(m.getZoneStayJson(), new TypeReference<LinkedHashMap<String, Integer>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String json(Object o) {
        try {
            return om.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
