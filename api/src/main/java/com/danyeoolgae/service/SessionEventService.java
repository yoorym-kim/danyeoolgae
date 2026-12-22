package com.danyeoolgae.service;

import com.danyeoolgae.entity.AnalysisResult;
import com.danyeoolgae.repository.AnalysisResultRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;

/** 저장된 워커 결과에서 세션 이벤트 타임라인을 읽는다. 형식은 docs/analysis-result.md. */
@Service
public class SessionEventService {
    public record Event(int trackId, String type, String label, int startSec, int endSec, String zone) {}

    private final AnalysisResultRepository results;
    private final ObjectMapper om;

    public SessionEventService(AnalysisResultRepository results, ObjectMapper om) {
        this.results = results;
        this.om = om;
    }

    /** 시작 시각 순. type이 null이면 전체를 돌려준다. */
    public List<Event> timeline(Long sessionId, String type) {
        List<Event> events = new ArrayList<>();
        for (AnalysisResult r : results.findBySessionId(sessionId)) {
            for (JsonNode e : parse(r.getPayload()).path("events")) {
                if (type != null && !type.equals(e.path("type").asText())) continue;
                events.add(new Event(e.path("trackId").asInt(), e.path("type").asText(null), e.path("label").asText(null),
                    e.path("startSec").asInt(), e.path("endSec").asInt(), e.path("zone").asText(null)));
            }
        }
        events.sort(Comparator.comparingInt(Event::startSec).thenComparingInt(Event::endSec).thenComparingInt(Event::trackId));
        return events;
    }

    private JsonNode parse(String payload) {
        try {
            return om.readTree(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
