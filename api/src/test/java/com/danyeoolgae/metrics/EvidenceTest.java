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
    void R009_scenesListEverythingWorthSeeing() throws Exception {
        String abnormal = "{\"trackId\":1,\"type\":\"ABNORMAL\",\"startSec\":300,\"endSec\":305}";
        JsonNode r = result(String.join(",", state(1, "WALKING", 0, 100, "거실"), state(1, "WALKING", 100, 110, "거실"),
            state(1, "PACING", 110, 200, "현관"), state(1, "LYING", 200, 600, "러그"), abnormal,
            state(1, "PACING", 600, 610, "거실"), state(1, "LYING", 610, 660, "러그")));
        List<Evidence.Scene> all = Evidence.scenes(r, "DOG", 60);
        // 근거도 불안 신호도 아닌 짧은 걷기(100~110)만 빠진다
        assertEquals(List.of(0, 110, 200, 300, 600, 610), all.stream().map(Evidence.Scene::startSec).toList());
        assertEquals(List.of("MOVE", "PACING", "REST", "ABNORMAL", "PACING", "REST"), all.stream().map(Evidence.Scene::kind).toList());
        assertEquals(Evidence.pick(r).stream().map(Evidence.Moment::reasons).toList(),
            all.stream().map(Evidence.Scene::reasons).filter(x -> !x.isEmpty()).toList());

        // 넘치면 근거로 고른 장면, 불안 신호, 긴 장면 순으로 남긴다
        int picked = Evidence.pick(r).size();
        assertEquals(Evidence.pick(r).stream().map(Evidence.Moment::startSec).toList(),
            Evidence.scenes(r, "DOG", picked).stream().map(Evidence.Scene::startSec).toList());
        assertTrue(Evidence.scenes(r, "DOG", picked + 1).stream().anyMatch(x -> x.startSec() == 600));
    }

    @Test
    void R009_noEventsMeansNoMoments() throws Exception {
        assertTrue(Evidence.pick(result("")).isEmpty());
    }

    @Test
    void R009_quietOutingStillShowsWhatWasSeen() throws Exception {
        // 불안 신호도 5분 이상의 안정도 없는 짧은 영상
        List<Evidence.Moment> m = Evidence.pick(result(String.join(",",
            state(1, "WALKING", 0, 20, null), state(1, "LYING", 20, 120, null), state(1, "WALKING", 120, 124, null))));
        assertEquals(List.of(Set.of("ACTIVE"), Set.of("REST")), m.stream().map(Evidence.Moment::reasons).toList());
        assertEquals(List.of(0, 20), m.stream().map(Evidence.Moment::startSec).toList());
    }

    @Test
    void R009_calmMomentMatchesReportWhenPostureIsUnknown() throws Exception {
        JsonNode r = result(String.join(",", state(1, "WALKING", 0, 30, null), state(1, "STILL", 30, 900, "거실")));
        assertEquals(30, MetricsCalculator.compute(r, 900).calmAfterSec());
        assertTrue(Evidence.pick(r).stream().anyMatch(x -> x.startSec() == 30 && x.reasons().contains("CALM")));
    }

    @Test
    void R009_timelineMergesSameState() throws Exception {
        JsonNode r = result(String.join(",", state(1, "SITTING", 0, 10, "거실"), state(1, "LYING", 10, 60, "러그"),
            state(1, "PACING", 60, 90, null), state(1, "STILL", 90, 120, "현관"), state(1, "STILL", 200, 220, "거실")));
        assertEquals(List.of(new Evidence.Span("REST", 0, 60), new Evidence.Span("PACING", 60, 90),
            new Evidence.Span("WAIT", 90, 120), new Evidence.Span("REST", 200, 220)), Evidence.timeline(r));
    }

    @Test
    void R009_unseenTimeKeepsTheLastPlace() throws Exception {
        JsonNode r = result(String.join(",",
            state(1, "WALKING", 30, 100, "거실"), state(1, "STANDING", 100, 200, "현관"), // 0~30은 아직 보인 적이 없다
            state(1, "LYING", 500, 600, null), state(1, "LYING", 609, 700, null), // 9초는 잠깐 놓친 것
            state(2, "WALKING", 200, 500, "주방"))); // 다른 개체는 상관없다
        assertEquals(List.of(new Evidence.Unseen(200, 500, "현관"), new Evidence.Unseen(700, 1800, null)), Evidence.unseen(r, 1800));
        assertTrue(Evidence.unseen(result(""), 1800).isEmpty());
        assertTrue(Evidence.unseen(result(state(1, "LYING", 0, 1795, "거실")), 1800).isEmpty());
    }

    @Test
    void R009_overlappingEventsAreNotUnseenAndTheLaterEndWins() throws Exception {
        JsonNode r = result(String.join(",", state(1, "LYING", 0, 300, "거실"), state(1, "WALKING", 50, 60, "현관")));
        assertEquals(List.of(new Evidence.Unseen(300, 600, "거실")), Evidence.unseen(r, 600));
    }
}
