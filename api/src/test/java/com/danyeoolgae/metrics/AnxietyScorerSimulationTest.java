package com.danyeoolgae.metrics;

import static com.danyeoolgae.service.analysis.AnxietyScorer.*;
import static org.junit.jupiter.api.Assertions.*;

import com.danyeoolgae.service.analysis.Features;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * 지어낸 외출로 불안지수의 성질을 잰다(docs/index-simulation.md). 실제 아이의 자료가 아니므로 정확도를 말하지 않는다.
 * 묻는 것: 평소와 같은 외출을 얼마나 잘못 알리나, 정말 달라진 외출을 얼마나 알아채나, 기준선은 몇 번이면 되나.
 */
class AnxietyScorerSimulationTest {
    private static final int DURATION = 10_000, PETS = 20_000;
    private static final double ALERT_Z = 2.0; // MetricsService.DEVIATION_Z

    /** 등급이 안정이 아닌 비율, 불안인 비율, 이탈 알림이 나가는 비율, 평균 지수. */
    private record Rates(double notStable, double anxious, double alert, double index) {}

    private static double clip(double v) { return Math.max(0, Math.min(1, v)); }

    /** 네 지표가 모두 level(0~1, 클수록 나쁨)인 외출. */
    private static Features outing(double[] level) {
        return new Features(DURATION, (int) (clip(level[0]) * DURATION), (int) ((1 - clip(level[1])) * DURATION),
            clip(level[2]), clip(level[3]), Map.of());
    }

    private static Features around(double usual, double spread, double shift, int shifted, Random rng) {
        double[] v = new double[4];
        for (int i = 0; i < 4; i++) v[i] = usual + rng.nextGaussian() * spread + (i < shifted ? shift : 0);
        return outing(v);
    }

    /** @param shifted 평소보다 shift만큼 나빠진 지표의 수(안정까지 시간부터 차례로) */
    private static Rates simulate(int sessions, double spread, double shift, int shifted) {
        Random rng = new Random(13);
        double notStable = 0, anxious = 0, alert = 0, index = 0;
        for (int pet = 0; pet < PETS; pet++) {
            double usual = 0.2 + 0.3 * rng.nextDouble();
            List<Features> past = new ArrayList<>();
            for (int i = 0; i < sessions; i++) past.add(around(usual, spread, 0, 0, rng));
            Baseline baseline = baselineOf(past);
            Features now = around(usual, spread, shift, shifted, rng);
            Score s = score(now, baseline);
            if (!s.grade().equals("STABLE")) notStable++;
            if (s.grade().equals("ANXIOUS")) anxious++;
            if (zScores(now, baseline).values().stream().anyMatch(z -> z >= ALERT_Z)) alert++;
            index += s.index();
        }
        return new Rates(notStable / PETS, anxious / PETS, alert / PETS, index / PETS);
    }

    @Test
    void R008_whatTheIndexDoesOnMadeUpOutings() {
        StringBuilder out = new StringBuilder("| 기준선 횟수 | 흔들림 | 달라진 지표 | 달라진 크기 | 경미 이상 | 불안 | 이탈 알림 | 평균 지수 |\n|---|---|---|---|---|---|---|---|\n");
        for (double spread : new double[] {0.05, 0.1, 0.2}) {
            for (int n : new int[] {3, 5, 10}) {
                for (double[] c : new double[][] {{0, 0}, {1, 0.3}, {4, 0.1}, {4, 0.2}, {4, 0.3}}) {
                    Rates r = simulate(n, spread, c[1], (int) c[0]);
                    out.append(String.format("| %d | %.2f | %d | %.1f | %.1f%% | %.1f%% | %.1f%% | %.0f |%n", n, spread, (int) c[0], c[1],
                        100 * r.notStable, 100 * r.anxious, 100 * r.alert, r.index));
                }
            }
        }
        System.out.println(out);
        Rates usual = simulate(10, 0.1, 0, 0), worse = simulate(10, 0.1, 0.3, 4);
        assertTrue(usual.anxious < 0.01, "평소와 같은 외출을 불안으로 보지 않는다");
        assertTrue(worse.anxious > 0.8, "네 지표가 모두 크게 나빠지면 불안으로 본다");
        assertTrue(simulate(3, 0.2, 0, 0).alert > simulate(10, 0.2, 0, 0).alert, "기록이 쌓이면 잘못된 알림이 줄어든다");
    }

    @Test
    void R008_oneBadMetricNeverMakesTheIndexGoDown() {
        Baseline usual = baselineOf(List.of(outing(new double[] {.3, .3, .3, .3}), outing(new double[] {.2, .2, .2, .2}), outing(new double[] {.4, .4, .4, .4})));
        for (int metric = 0; metric < 4; metric++) {
            int before = -1;
            for (double v = 0; v <= 1; v += 0.05) {
                double[] level = {.3, .3, .3, .3};
                level[metric] = v;
                int index = score(outing(level), usual).index();
                assertTrue(index >= before, "지표 " + metric);
                before = index;
            }
        }
    }
}
