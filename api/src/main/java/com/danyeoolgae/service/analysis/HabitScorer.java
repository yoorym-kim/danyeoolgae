package com.danyeoolgae.service.analysis;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * R008 고양이의 불안지수. 스트레스를 받은 고양이는 덜 움직이고 숨는 쪽으로 바뀌므로, 많이 움직일수록 올라가는 {@link AnxietyScorer}를 쓰지 않는다.
 * 근거와 정한 기준은 docs/cat-signals.md에 있고, 모든 값은 실제 외출로 확인하지 않은 제안값이다.
 */
public final class HabitScorer {
    public static final int MIN_BASELINE_SESSIONS = AnxietyScorer.MIN_BASELINE_SESSIONS;
    /** 화면에 보인 시간이 영상의 이 비율보다 적으면 숨은 것인지 화면 밖인지 알 수 없어 쓰지 않는다. */
    static final double MIN_VISIBLE = 0.5;
    /** 외출이 길수록 누워 쉬는 비율이 늘어, 길이가 이 배수 안인 외출끼리만 비교한다. */
    static final double SIMILAR_LENGTH = 2.0;
    /** 한 값이 평소에서 벗어났다고 보는 크기(표준편차 단위)와, 불안 등급에 필요한 벗어난 값의 수. */
    static final double DEVIATED_Z = 2.0;
    static final int DEVIATED_COUNT = 2;

    /**
     * 화면에 보인 시간에서 차지한 비율(0~1). rest 숨는 곳 밖에서 누움, hidden 숨는 곳에 있음, grooming 그루밍.
     * activity는 보인 시간 1분에 움직인 거리(화면 너비 단위, 1에서 자른다).
     */
    public record Habits(double rest, double hidden, double activity, double grooming, int durationSec) {
        @JsonIgnore
        boolean similar(Habits o) {
            return Math.max(durationSec, o.durationSec) <= SIMILAR_LENGTH * Math.min(durationSec, o.durationSec);
        }
    }

    /** 점수를 낼 수 없으면 index는 null, grade는 UNKNOWN이고 baseline은 비어 있다. */
    public record Result(Integer index, String grade, Map<String, AnxietyScorer.Stat> baseline) {}

    private enum Worse { LESS, MORE, EITHER }
    private record Value(String name, ToDoubleFunction<Habits> of, Worse worse) {}

    private static final List<Value> VALUES = List.of(
        new Value("restRatio", Habits::rest, Worse.LESS),
        new Value("hiddenRatio", Habits::hidden, Worse.MORE),
        new Value("activity", Habits::activity, Worse.EITHER),
        new Value("groomingRatio", Habits::grooming, Worse.EITHER));

    private HabitScorer() {}

    /** 보인 시간이 모자라면 null. */
    public static Habits measure(JsonNode result, int durationSec) {
        int visible = MetricsCalculator.visibleSec(result, durationSec);
        if (visible == 0 || visible < MIN_VISIBLE * durationSec) return null;
        int rest = 0, hidden = 0, grooming = 0;
        for (JsonNode e : MetricsCalculator.eventsOfPrimary(result.path("events"))) {
            if (!"STATE".equals(e.path("type").asText())) continue;
            int length = e.path("endSec").asInt() - e.path("startSec").asInt();
            boolean hiding = MetricsCalculator.isHidingZone(e.path("zone").asText(null));
            if (hiding) hidden += length;
            else if ("LYING".equals(e.path("label").asText())) rest += length;
            if ("GROOMING".equals(e.path("label").asText())) grooming += length;
        }
        double distance = 0;
        Integer track = MetricsCalculator.primaryTrack(result.path("events"));
        for (JsonNode t : result.path("tracks")) if (t.path("trackId").asInt() == track) distance = t.path("distance").asDouble();
        return new Habits(ratio(rest, visible), ratio(hidden, visible), Math.min(1, distance * 60 / visible), ratio(grooming, visible), durationSec);
    }

    /** @param previous 앞선 외출을 최신순으로. 길이가 비슷한 것만 골라 쓴다 */
    public static Result score(Habits h, List<Habits> previous) {
        List<Habits> usual = previous.stream().filter(h::similar).limit(AnxietyScorer.BASELINE_WINDOW).toList();
        if (usual.size() < MIN_BASELINE_SESSIONS) return new Result(null, "UNKNOWN", Map.of());
        Map<String, AnxietyScorer.Stat> baseline = new LinkedHashMap<>();
        double total = 0;
        int deviated = 0;
        for (Value v : VALUES) {
            AnxietyScorer.Stat stat = AnxietyScorer.stat(usual.stream().mapToDouble(v.of).toArray());
            baseline.put(v.name, stat);
            double z = AnxietyScorer.z(v.of.applyAsDouble(h), stat);
            if (v.worse == Worse.LESS) z = -z;
            // 어느 쪽이든 나쁜 값은 우연히 벗어날 일이 두 배라 평소에도 점수가 높게 나온다. 그만큼 반 칸을 뺀다
            if (v.worse == Worse.EITHER) z = Math.abs(z) - 0.5;
            if (z >= DEVIATED_Z) deviated++;
            total += AnxietyScorer.points(z) / VALUES.size();
        }
        int index = (int) Math.round(total);
        String grade = AnxietyScorer.gradeOf(index);
        return new Result(index, "ANXIOUS".equals(grade) && deviated < DEVIATED_COUNT ? "MILD" : grade, baseline);
    }

    public static Map<String, Double> values(Habits h) {
        Map<String, Double> out = new LinkedHashMap<>();
        VALUES.forEach(v -> out.put(v.name, v.of.applyAsDouble(h)));
        return out;
    }

    private static double ratio(int seconds, int visible) { return Math.min(1, (double) seconds / visible); }
}
