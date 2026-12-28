package com.danyeoolgae.metrics;

import static org.junit.jupiter.api.Assertions.*;

import com.danyeoolgae.service.analysis.Evidence;
import com.danyeoolgae.service.analysis.HabitScorer;
import com.danyeoolgae.service.analysis.HabitScorer.Habits;
import com.danyeoolgae.service.analysis.MetricsCalculator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** R008 고양이의 안정·불안 기준(docs/cat-signals.md). */
class HabitScorerTest {
    private static String state(String label, int from, int to, String zone) {
        return "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"" + label + "\",\"startSec\":" + from + ",\"endSec\":" + to
            + (zone == null ? "" : ",\"zone\":\"" + zone + "\"") + "}";
    }

    private static JsonNode result(double distance, String... states) throws Exception {
        return new ObjectMapper().readTree("{\"tracks\":[{\"trackId\":1,\"distance\":" + distance + ",\"turns\":9}],\"events\":[" + String.join(",", states) + "]}");
    }

    private static Habits h(double rest, double hidden, double activity, double grooming) { return new Habits(rest, hidden, activity, grooming, 1800); }

    private static List<Habits> same(Habits h, int times) { return Collections.nCopies(times, h); }

    @Test
    void R008_measuresSharesOfTheVisibleTime() throws Exception {
        JsonNode r = result(5, state("LYING", 0, 300, "소파"), state("LYING", 300, 500, "숨는 곳"), state("GROOMING", 500, 600, null), state("WALKING", 600, 1000, null));
        assertEquals(new Habits(0.3, 0.2, 0.3, 0.1, 1800), HabitScorer.measure(r, 1800));
        assertNull(HabitScorer.measure(r, 2001), "절반도 보이지 않으면 재지 않는다");
    }

    @Test
    void R001_lyingInTheHidingPlaceIsNotCalm() throws Exception {
        JsonNode hiding = result(0, state("LYING", 0, 600, "숨숨집"));
        assertNull(MetricsCalculator.compute(hiding, 600, "CAT").calmAfterSec());
        assertEquals(List.of("WAIT"), Evidence.timeline(hiding, "CAT").stream().map(Evidence.Span::kind).toList());
        assertEquals(0, MetricsCalculator.compute(hiding, 600).calmAfterSec(), "강아지의 계산은 그대로다");

        JsonNode resting = result(0, state("SITTING", 0, 200, null), state("GROOMING", 200, 600, "소파"));
        assertEquals(0, MetricsCalculator.compute(resting, 600, "CAT").calmAfterSec());
        assertNull(MetricsCalculator.compute(result(9, state("PACING", 0, 600, "현관")), 600, "CAT").anxietyOnsetSec());
        assertTrue(Evidence.pick(result(9, state("PACING", 0, 600, "현관")), "CAT").stream().noneMatch(m -> m.reasons().contains("ONSET")));
    }

    @Test
    void R008_noScoreUntilThreeOutingsOfSimilarLength() {
        Habits now = h(.5, .1, .3, .1), shorter = new Habits(.5, .1, .3, .1, 600);
        assertNull(HabitScorer.score(now, same(now, 2)).index());
        List<Habits> mixed = new ArrayList<>(same(shorter, 5));
        mixed.addAll(same(now, 2));
        assertEquals("UNKNOWN", HabitScorer.score(now, mixed).grade());
        mixed.add(now);
        assertEquals("STABLE", HabitScorer.score(now, mixed).grade());
    }

    @Test
    void R008_stillAndHidingCatIsAnxiousAndOneSignalIsNot() {
        List<Habits> usual = same(h(.5, .1, .4, .2), 5);
        assertEquals("ANXIOUS", HabitScorer.score(h(.1, .7, .05, .0), usual).grade());
        assertNotEquals("ANXIOUS", HabitScorer.score(h(.5, .9, .4, .2), usual).grade());
        // 활동량과 그루밍은 늘어도 줄어도 올라간다
        int base = HabitScorer.score(h(.5, .1, .4, .2), usual).index();
        for (Habits x : List.of(h(.5, .1, .8, .2), h(.5, .1, .0, .2), h(.5, .1, .4, .5), h(.5, .1, .4, .0))) {
            assertTrue(HabitScorer.score(x, usual).index() > base);
        }
        assertTrue(HabitScorer.score(h(.9, .0, .4, .2), usual).index() <= base, "더 쉬고 덜 숨으면 올라가지 않는다");
    }

    /** 지어낸 외출로 잰 성질이며 정확도가 아니다. 표는 docs/index-simulation.md에 옮긴다. */
    @Test
    void R008_simulation() {
        StringBuilder out = new StringBuilder("| 흔들림 | 평소 기록 | 달라진 값 | 크기 | 경미 이상 | 불안 | 평균 지수 |\n|---|---|---|---|---|---|---|\n");
        for (double spread : new double[] {0.05, 0.1, 0.2}) {
            for (int n : new int[] {3, 10}) {
                for (double[] c : new double[][] {{0, 0}, {1, 0.3}, {2, 0.3}, {4, 0.2}, {4, 0.3}}) {
                    double[] r = simulate(n, spread, (int) c[0], c[1]);
                    out.append(String.format("| %.2f | %d회 | %d개 | %.1f | %.1f%% | %.1f%% | %.0f |%n", spread, n, (int) c[0], c[1], 100 * r[0], 100 * r[1], r[2]));
                }
            }
        }
        System.out.println(out);
        assertTrue(simulate(10, 0.1, 0, 0)[1] < 0.01, "평소와 같은 외출을 불안으로 보지 않는다");
        assertTrue(simulate(10, 0.1, 4, 0.3)[1] > simulate(10, 0.1, 1, 0.3)[1]);
    }

    /** 쉼은 줄고, 숨음은 늘고, 활동은 줄고, 그루밍은 느는 쪽으로 차례로 shifted개를 바꾼다. {경미 이상, 불안, 평균 지수}. */
    private static double[] simulate(int sessions, double spread, int shifted, double shift) {
        Random rng = new Random(13);
        int pets = 20_000;
        double mild = 0, anxious = 0, index = 0;
        for (int p = 0; p < pets; p++) {
            double[] usual = new double[4];
            for (int i = 0; i < 4; i++) usual[i] = 0.35 + 0.3 * rng.nextDouble();
            List<Habits> past = new ArrayList<>();
            for (int i = 0; i < sessions; i++) past.add(around(usual, spread, 0, 0, rng));
            HabitScorer.Result r = HabitScorer.score(around(usual, spread, shifted, shift, rng), past);
            if (!r.grade().equals("STABLE")) mild++;
            if (r.grade().equals("ANXIOUS")) anxious++;
            index += r.index();
        }
        return new double[] {mild / pets, anxious / pets, index / pets};
    }

    private static Habits around(double[] usual, double spread, int shifted, double shift, Random rng) {
        double[] v = new double[4];
        int[] way = {-1, 1, -1, 1};
        for (int i = 0; i < 4; i++) v[i] = Math.max(0, Math.min(1, usual[i] + rng.nextGaussian() * spread + (i < shifted ? way[i] * shift : 0)));
        return h(v[0], v[1], v[2], v[3]);
    }
}
