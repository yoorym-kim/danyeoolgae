package com.danyeoolgae.metrics;

import com.danyeoolgae.session.Session;
import com.danyeoolgae.session.SessionPetRepository;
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
    private final SessionMetricsRepository repo;
    private final SessionPetRepository sessionPets;
    private final ObjectMapper om;

    public MetricsService(SessionMetricsRepository repo, SessionPetRepository sessionPets, ObjectMapper om) {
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
