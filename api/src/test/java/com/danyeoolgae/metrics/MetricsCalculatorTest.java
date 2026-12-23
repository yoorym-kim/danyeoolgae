package com.danyeoolgae.metrics;

import com.danyeoolgae.service.analysis.AnxietyScorer;
import com.danyeoolgae.service.analysis.Features;
import com.danyeoolgae.service.analysis.MetricsCalculator;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class MetricsCalculatorTest {
    private final ObjectMapper om = new ObjectMapper();

    private JsonNode json(String s) throws Exception { return om.readTree(s); }

    @Test
    void calmOnsetDoorAndPacing() throws Exception {
        // 30분 영상: 0~120초 현관에서 서성임, 120~500 눕기(380초 이어짐), 이후 서 있음
        JsonNode r = json("""
            {"tracks":[{"trackId":1,"distance":30,"turns":60}],
             "events":[
              {"trackId":1,"type":"STATE","label":"PACING","startSec":0,"endSec":120,"zone":"현관"},
              {"trackId":1,"type":"STATE","label":"LYING","startSec":120,"endSec":300,"zone":"러그"},
              {"trackId":1,"type":"STATE","label":"LYING","startSec":300,"endSec":500,"zone":"러그"},
              {"trackId":1,"type":"STATE","label":"STANDING","startSec":500,"endSec":1800,"zone":"거실"}],
             "placeStats":[{"trackId":1,"zone":"현관","seconds":180},{"trackId":1,"zone":"러그","seconds":380},{"trackId":1,"zone":"거실","seconds":1240}]}
            """);
        Features f = MetricsCalculator.compute(r, 1800);
        assertEquals(120, f.calmAfterSec());          // 눕기 두 구간이 이어져 380초 ≥ 300초
        assertEquals(0, f.anxietyOnsetSec());          // 시작부터 서성임
        assertEquals(0.1, f.doorZoneRatio(), 1e-9);    // 180/1800
        assertEquals(0.5 * 1.0 + 0.5 * 1.0, f.pacingScore(), 1e-9); // 30/30분=1.0/분, 60/30분=2.0/분 → 둘 다 기준값
    }

    @Test
    void visibleTimeAddsOnlyThePrimaryTracksStatesWithinTheVideo() throws Exception {
        JsonNode r = json("""
            {"events":[{"trackId":1,"type":"STATE","label":"LYING","startSec":0,"endSec":100},
                       {"trackId":1,"type":"ABNORMAL","startSec":50,"endSec":90},
                       {"trackId":1,"type":"STATE","label":"STILL","startSec":400,"endSec":450},
                       {"trackId":2,"type":"STATE","label":"LYING","startSec":0,"endSec":30}]}
            """);
        assertEquals(150, MetricsCalculator.visibleSec(r, 600));
        assertEquals(120, MetricsCalculator.visibleSec(r, 120));
        assertEquals(0, MetricsCalculator.visibleSec(json("{\"events\":[]}"), 600));
    }

    @Test
    void shortCalmDoesNotCountAndNoOnsetIsNull() throws Exception {
        JsonNode r = json("""
            {"tracks":[{"trackId":1,"distance":0,"turns":0}],
             "events":[{"trackId":1,"type":"STATE","label":"LYING","startSec":0,"endSec":200,"zone":"러그"},
                       {"trackId":1,"type":"STATE","label":"STANDING","startSec":200,"endSec":600,"zone":"러그"}],
             "placeStats":[]}
            """);
        Features f = MetricsCalculator.compute(r, 600);
        assertNull(f.calmAfterSec());
        assertNull(f.anxietyOnsetSec());
        assertEquals(1.0, f.calmDelay());
        assertEquals(0.0, f.onsetEarliness());
    }

    @Test
    void doorStayWithoutCalmIsOnsetAndAbnormalCounts() throws Exception {
        JsonNode r = json("""
            {"tracks":[],
             "events":[{"trackId":1,"type":"STATE","label":"STANDING","startSec":30,"endSec":200,"zone":"현관"},
                       {"trackId":1,"type":"ABNORMAL","startSec":10,"endSec":20}],
             "placeStats":[]}
            """);
        assertEquals(10, MetricsCalculator.compute(r, 600).anxietyOnsetSec());
    }

    @Test
    void stillIsCalmOnlyAwayFromTheDoor() throws Exception {
        String still = "{\"events\":[{\"trackId\":1,\"type\":\"STATE\",\"label\":\"STILL\",\"startSec\":50,\"endSec\":500,\"zone\":\"%s\"}]}";
        Features rug = MetricsCalculator.compute(json(still.formatted("러그")), 600);
        assertEquals(50, rug.calmAfterSec());
        assertNull(rug.anxietyOnsetSec());
        Features door = MetricsCalculator.compute(json(still.formatted("현관")), 600);
        assertNull(door.calmAfterSec());
        assertEquals(50, door.anxietyOnsetSec()); // 문 앞에서 움직이지 않고 기다리는 것은 안정이 아니다
    }

    @Test
    void emptyEventsHasNoData() throws Exception {
        assertFalse(MetricsCalculator.hasData(json("{\"events\":[]}")));
    }

    private Features f(double calm, double door) {
        int d = 1000;
        return new Features(d, calm >= 1 ? null : (int) (calm * d), null, door, 0.3, java.util.Map.of());
    }

    @Test
    void baselineNeedsThreeSessionsAndScoresRelativeToIt() {
        assertNull(AnxietyScorer.baselineOf(List.of(f(0.3, 0.1), f(0.3, 0.1))));
        List<Features> prev = List.of(f(0.3, 0.10), f(0.3, 0.12), f(0.3, 0.08));
        AnxietyScorer.Baseline b = AnxietyScorer.baselineOf(prev);
        assertNotNull(b);
        // 평소와 같은 세션은 낮은 점수, 문 구역 체류가 크게 늘면 점수가 오른다
        int usual = AnxietyScorer.score(f(0.3, 0.10), b).index();
        int worse = AnxietyScorer.score(f(0.3, 0.60), b).index();
        assertTrue(worse > usual + 10, usual + " vs " + worse);
        assertTrue(worse <= 100 && usual >= 0);
    }

    @Test
    void gradesFollowIndexBands() {
        Features calm = new Features(1000, 0, null, 0.0, 0.0, java.util.Map.of());
        Features bad = new Features(1000, null, 0, 0.9, 1.0, java.util.Map.of());
        assertEquals("STABLE", AnxietyScorer.score(calm, AnxietyScorer.GENERAL).grade());
        assertEquals("ANXIOUS", AnxietyScorer.score(bad, AnxietyScorer.GENERAL).grade());
    }
}
