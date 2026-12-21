package com.danyeoolgae.service;

import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.service.analysis.AnxietyScorer;

import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.service.analysis.Features;
import com.danyeoolgae.service.analysis.MetricsCalculator;

import com.danyeoolgae.service.NotificationService;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.repository.SessionPetRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /** 분석 결과를 받은 트랜잭션 안에서 호출한다. 이미 계산된 세션이면 건너뛴다. */
    public void computeAndStore(Session session, JsonNode result, int durationSec) {
        if (repo.findBySessionId(session.getId()).isPresent()) return;
        Long petId = sessionPets.findBySessionIdIn(List.of(session.getId())).get(0).getPetId();
        Features f = MetricsCalculator.compute(result, durationSec);
        String zoneJson = json(f.zoneStaySec());
        if (!MetricsCalculator.hasData(result)) {
            // 행동이 하나도 인식되지 않으면 점수를 꾸며내지 않는다
            repo.save(new SessionMetrics(session.getId(), petId, f, null, "UNKNOWN", false, null, zoneJson));
            return;
        }
        List<SessionMetrics> prev = repo.findByPetIdAndSessionIdLessThanAndAnxietyIndexNotNullOrderBySessionIdDesc(petId, session.getId());
        AnxietyScorer.Baseline baseline = AnxietyScorer.baselineOf(prev.stream().map(m -> m.toFeatures(Map.of())).toList());
        boolean learning = baseline == null;
        AnxietyScorer.Score score = AnxietyScorer.score(f, learning ? AnxietyScorer.GENERAL : baseline);
        repo.save(new SessionMetrics(session.getId(), petId, f, score.index(), score.grade(), learning,
            learning ? null : json(AnxietyScorer.asMap(baseline)), zoneJson));
        if (!learning) {
            // 학습 기간에는 이탈 알림을 보내지 않는다. 가장 크게 벗어난 지표가 기준 이상일 때만 알린다.
            AnxietyScorer.zScores(f, baseline).entrySet().stream().max(Map.Entry.comparingByValue())
                .filter(e -> e.getValue() >= DEVIATION_Z)
                .ifPresent(e -> notifications.baselineDeviation(session.getHouseholdId(), session.getId(), petId, e.getKey(), e.getValue()));
        }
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
