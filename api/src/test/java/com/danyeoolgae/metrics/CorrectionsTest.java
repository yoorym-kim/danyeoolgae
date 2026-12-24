package com.danyeoolgae.metrics;

import static org.junit.jupiter.api.Assertions.*;

import com.danyeoolgae.service.analysis.Corrections;
import com.danyeoolgae.service.analysis.Corrections.Actual;
import com.danyeoolgae.service.analysis.Corrections.Correction;
import com.danyeoolgae.service.analysis.Evidence;
import com.danyeoolgae.service.analysis.Evidence.Span;
import com.danyeoolgae.service.analysis.Features;
import com.danyeoolgae.service.analysis.MetricsCalculator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** R009 보호자가 고친 구간을 분석 결과에 덧씌우는 규칙. */
class CorrectionsTest {
    /** 20분 영상. 현관에서 서성이다(0~200) 서 있고(200~400) 거실에서 눕는다. 이동은 서성임에서만 나왔다. */
    private static final String RESULT = "{\"tracks\":[{\"trackId\":7,\"distance\":10,\"turns\":20}],\"events\":["
        + "{\"trackId\":7,\"type\":\"STATE\",\"label\":\"PACING\",\"startSec\":0,\"endSec\":200,\"zone\":\"현관\",\"snapshotKey\":\"p\"},"
        + "{\"trackId\":7,\"type\":\"ABNORMAL\",\"startSec\":50,\"endSec\":90},"
        + "{\"trackId\":7,\"type\":\"STATE\",\"label\":\"STANDING\",\"startSec\":200,\"endSec\":400,\"zone\":\"현관\",\"snapshotKey\":\"s\"},"
        + "{\"trackId\":7,\"type\":\"STATE\",\"label\":\"LYING\",\"startSec\":400,\"endSec\":1200,\"zone\":\"거실\"},"
        + "{\"trackId\":8,\"type\":\"STATE\",\"label\":\"PACING\",\"startSec\":0,\"endSec\":30,\"zone\":\"현관\"}],"
        + "\"placeStats\":[{\"trackId\":7,\"zone\":\"현관\",\"seconds\":400},{\"trackId\":7,\"zone\":\"거실\",\"seconds\":800},{\"trackId\":8,\"zone\":\"현관\",\"seconds\":30}]}";

    private static JsonNode apply(Correction... c) throws Exception {
        JsonNode original = new ObjectMapper().readTree(RESULT);
        JsonNode out = Corrections.apply(original, List.of(c), 1200);
        assertEquals(new ObjectMapper().readTree(RESULT), original); // 받은 결과는 바꾸지 않는다
        return out;
    }

    private static Correction fix(int start, int end, Actual actual) { return new Correction(start, end, actual); }
    private static Features features(JsonNode r) { return MetricsCalculator.compute(r, 1200); }

    @Test
    void R009_nothingToFixKeepsTheOriginal() throws Exception {
        assertEquals(new ObjectMapper().readTree(RESULT), apply());
        assertEquals(new ObjectMapper().readTree(RESULT), apply(fix(1200, 1300, Actual.REST))); // 짧아진 영상 밖의 구간
    }

    @Test
    void R009_restReplacesAnxiousSignals() throws Exception {
        JsonNode r = apply(fix(0, 400, Actual.REST));
        Features f = features(r);
        assertNull(f.anxietyOnsetSec()); // 겹친 이상 신호도 함께 사라진다
        assertEquals(0, f.calmAfterSec());
        assertEquals(0, f.pacingScore());
        assertEquals(400.0 / 1200, f.doorZoneRatio(), 1e-9); // 있던 자리는 그대로다
        assertEquals(List.of(new Span("REST", 0, 1200)), Evidence.timeline(r));
        assertEquals("현관", Evidence.pick(r).get(0).zone());
    }

    @Test
    void R009_movingAtTheDoorIsNotWaitingAndPartialFixKeepsTheRest() throws Exception {
        JsonNode r = apply(fix(100, 400, Actual.MOVE));
        assertEquals(List.of(new Span("PACING", 0, 100), new Span("MOVE", 100, 400), new Span("REST", 400, 1200)), Evidence.timeline(r));
        assertEquals(0, features(r).anxietyOnsetSec());
        // 움직인 200초 중 100초만 서성임으로 남는다: 이동 5, 전환 10 / 20분
        assertEquals(0.5 * 5 / 20 + 0.5 * 10 / 20 / 2, features(r).pacingScore(), 1e-9);
        assertNull(features(apply(fix(0, 400, Actual.MOVE))).anxietyOnsetSec());
        // 캡처는 원래 구간의 가운데(100초)를 찍은 것이라 앞 조각에는 남기지 않는다
        assertTrue(Evidence.pick(r).stream().allMatch(m -> m.snapshotKey() == null));
    }

    @Test
    void R009_absentTimeIsNotSeen() throws Exception {
        JsonNode r = apply(fix(0, 300, Actual.ABSENT));
        assertEquals(900, MetricsCalculator.visibleSec(r, 1200));
        assertEquals(Map.of("현관", 100, "거실", 800), features(r).zoneStaySec());
        assertEquals(300, features(r).anxietyOnsetSec()); // 남은 100초도 문 앞에서 기다린 시간이다
        JsonNode none = apply(fix(0, 1200, Actual.ABSENT));
        assertFalse(MetricsCalculator.hasData(none));
        assertTrue(features(none).zoneStaySec().isEmpty());
    }

    @Test
    void R009_missedPacingAddsMovementAndConfirmingChangesNothing() throws Exception {
        assertEquals(features(apply()).pacingScore(), features(apply(fix(0, 200, Actual.PACING))).pacingScore(), 1e-9);
        Features f = features(apply(fix(600, 720, Actual.PACING))); // 2분: 이동 2, 전환 4를 더한다
        assertEquals(0.5 * 12 / 20 + 0.5 * 24 / 20 / 2, f.pacingScore(), 1e-9);
        assertEquals(720, f.calmAfterSec()); // 400~600초는 5분이 안 된다
    }

    @Test
    void R009_invalidOrOverlappingRangesAreDropped() {
        assertEquals(List.of(fix(0, 10, Actual.REST), fix(10, 1200, Actual.MOVE)), Corrections.valid(List.of(fix(10, 1200, Actual.MOVE), fix(0, 10, Actual.REST),
            fix(5, 5, Actual.REST), fix(-1, 3, Actual.REST), fix(1100, 1201, Actual.REST), fix(9, 11, Actual.REST)), 1200));
        assertEquals(20, Corrections.valid(java.util.stream.IntStream.range(0, 25).mapToObj(i -> fix(i, i + 1, Actual.REST)).toList(), 1200).size());
    }
}
