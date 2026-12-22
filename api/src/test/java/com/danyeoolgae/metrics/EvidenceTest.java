package com.danyeoolgae.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.danyeoolgae.service.analysis.Evidence;
import com.danyeoolgae.service.analysis.MetricsCalculator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** R009 리포트 근거 구간 선정. */
class EvidenceTest {
    private static JsonNode result(String events) throws Exception { return new ObjectMapper().readTree("{\"events\":[" + events + "]}"); }

    private static String state(int track, String label, int start, int end, String zone) {
        return "{\"trackId\":" + track + ",\"type\":\"STATE\",\"label\":\"" + label + "\",\"startSec\":" + start + ",\"endSec\":" + end
            + (zone == null ? "" : ",\"zone\":\"" + zone + "\"") + "}";
    }

    @Test
    void R009_picksMomentsInOrderAndMergesReasons() throws Exception {
        JsonNode r = result(String.join(",",
            state(1, "WALKING", 0, 100, "거실"), state(1, "PACING", 100, 150, "현관"), state(1, "STANDING", 150, 400, "현관"),
            state(1, "PACING", 400, 600, "거실"), "{\"trackId\":1,\"type\":\"ABNORMAL\",\"startSec\":500,\"endSec\":520}",
            state(1, "LYING", 600, 1800, "러그"), state(2, "PACING", 0, 50, "현관")));
        List<Evidence.Moment> m = Evidence.pick(r);
        assertEquals(List.of(100, 150, 400, 500, 600), m.stream().map(Evidence.Moment::startSec).toList());
        assertEquals(List.of(Set.of("ONSET"), Set.of("DOOR"), Set.of("PACING"), Set.of("ABNORMAL"), Set.of("CALM")),
            m.stream().map(Evidence.Moment::reasons).toList());
        // 리포트에 적히는 시각과 같은 구간이어야 한다
        var f = MetricsCalculator.compute(r, 1800);
        assertEquals(f.anxietyOnsetSec(), m.get(0).startSec());
        assertEquals(f.calmAfterSec(), m.get(4).startSec());

        List<Evidence.Moment> one = Evidence.pick(result(state(1, "PACING", 10, 90, "현관")));
        assertEquals(1, one.size());
        assertEquals(Set.of("ONSET", "DOOR", "PACING"), one.get(0).reasons());
    }

    @Test
    void R009_noEventsMeansNoMoments() throws Exception {
        assertTrue(Evidence.pick(result("")).isEmpty());
        assertTrue(Evidence.pick(result(state(1, "LYING", 0, 100, null))).isEmpty()); // 5분이 안 되면 진정으로 보지 않는다
    }
}
