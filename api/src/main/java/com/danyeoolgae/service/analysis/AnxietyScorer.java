package com.danyeoolgae.service.analysis;

import java.util.List;
import java.util.Map;

/**
 * 불안지수(0~100): 네 지표를 그 아이의 기준선(평균·표준편차) 대비 편차로 점수화해 가중 합산한다.
 * 기준선이 아직 없으면(첫 3회) 일반 기준값으로 계산하고 learning=true로 표시한다.
 * 의학적 점수가 아니라 평소 대비 상대 지표다. 가중치·구간·일반 기준값은 자체 영상으로 보정해야 하는 제안값이다.
 */
public final class AnxietyScorer {
    public static final int MIN_BASELINE_SESSIONS = 3;
    public static final int BASELINE_WINDOW = 10;
    static final double MIN_STD = 0.1;
    static final double STABLE_BELOW = 35, MILD_BELOW = 60;

    public record Stat(double mean, double std) {}
    public record Baseline(Stat calmDelay, Stat onsetEarliness, Stat doorZoneRatio, Stat pacingScore) {}
    public record Score(int index, String grade) {}

    /** 일반 기준값(제안값). */
    public static final Baseline GENERAL = new Baseline(
        new Stat(0.30, 0.25), new Stat(0.30, 0.25), new Stat(0.15, 0.15), new Stat(0.30, 0.25));

    private AnxietyScorer() {}

    /** 이전 세션들의 지표로 기준선을 만든다. 세션이 MIN_BASELINE_SESSIONS 미만이면 null. */
    public static Baseline baselineOf(List<Features> previous) {
        if (previous.size() < MIN_BASELINE_SESSIONS) return null;
        List<Features> recent = previous.subList(0, Math.min(previous.size(), BASELINE_WINDOW));
        return new Baseline(
            stat(recent.stream().mapToDouble(Features::calmDelay).toArray()),
            stat(recent.stream().mapToDouble(Features::onsetEarliness).toArray()),
            stat(recent.stream().mapToDouble(Features::doorZoneRatio).toArray()),
            stat(recent.stream().mapToDouble(Features::pacingScore).toArray()));
    }

    public static Score score(Features f, Baseline b) {
        double total = 0.30 * s(f.calmDelay(), b.calmDelay())
            + 0.25 * s(f.onsetEarliness(), b.onsetEarliness())
            + 0.25 * s(f.doorZoneRatio(), b.doorZoneRatio())
            + 0.20 * s(f.pacingScore(), b.pacingScore());
        int index = (int) Math.round(Math.max(0, Math.min(100, total)));
        return new Score(index, gradeOf(index));
    }

    static String gradeOf(int index) { return index < STABLE_BELOW ? "STABLE" : index < MILD_BELOW ? "MILD" : "ANXIOUS"; }

    /** 기준선과 같으면 20점, 표준편차 1만큼 나쁠 때마다 20점씩 더한다(0~100으로 제한). */
    private static double s(double value, Stat stat) {
        return points(z(value, stat));
    }

    static double points(double z) { return Math.max(0, Math.min(100, 20 + 20 * z)); }

    static Stat stat(double[] v) {
        double mean = 0;
        for (double x : v) mean += x;
        mean /= v.length;
        double var = 0;
        for (double x : v) var += (x - mean) * (x - mean);
        return new Stat(mean, Math.sqrt(var / v.length));
    }

    /** 지표별 편차(표준편차 단위). 이탈 알림 판단에 쓴다. */
    public static Map<String, Double> zScores(Features f, Baseline b) {
        return Map.of(
            "calmDelay", z(f.calmDelay(), b.calmDelay()),
            "onsetEarliness", z(f.onsetEarliness(), b.onsetEarliness()),
            "doorZoneRatio", z(f.doorZoneRatio(), b.doorZoneRatio()),
            "pacingScore", z(f.pacingScore(), b.pacingScore()));
    }

    static double z(double value, Stat stat) {
        return (value - stat.mean()) / Math.max(stat.std(), MIN_STD);
    }

    public static Map<String, Stat> asMap(Baseline b) {
        return Map.of("calmDelay", b.calmDelay(), "onsetEarliness", b.onsetEarliness(),
            "doorZoneRatio", b.doorZoneRatio(), "pacingScore", b.pacingScore());
    }
}
