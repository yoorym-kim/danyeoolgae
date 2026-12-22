package com.danyeoolgae.service.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 리포트 결과가 영상의 어느 구간에서 나왔는지 고른다. 지표 계산과 같은 규칙을 써서 서로 어긋나지 않게 한다. */
public final class Evidence {
    /**
     * reasons: ONSET 불안 신호 시작, DOOR 문 앞에 가장 오래 머묾, PACING 가장 오래 서성임, ABNORMAL 평소와 다른 행동 신호, CALM 진정 시작.
     * 한 구간이 여러 이유가 될 수 있다.
     */
    public record Moment(Set<String> reasons, int startSec, int endSec, String zone, String snapshotKey) {}

    private Evidence() {}

    /** 한 개체의 결과에서 고른 구간을 시작 시각 순으로. 행동이 없으면 비어 있다. */
    public static List<Moment> pick(JsonNode result) {
        List<JsonNode> events = MetricsCalculator.eventsOfPrimary(result.path("events"));
        Map<JsonNode, Set<String>> picked = new LinkedHashMap<>();
        first(events, MetricsCalculator::isOnset).ifPresent(e -> add(picked, e, "ONSET"));
        longest(events, e -> state(e) && !calm(e) && MetricsCalculator.isDoorZone(e.path("zone").asText(null)))
            .ifPresent(e -> add(picked, e, "DOOR"));
        longest(events, e -> state(e) && "PACING".equals(e.path("label").asText())).ifPresent(e -> add(picked, e, "PACING"));
        first(events, e -> "ABNORMAL".equals(e.path("type").asText())).ifPresent(e -> add(picked, e, "ABNORMAL"));
        Integer calmAt = MetricsCalculator.firstCalm(events);
        if (calmAt != null) {
            first(events, e -> state(e) && calm(e) && e.path("startSec").asInt() == calmAt).ifPresent(e -> add(picked, e, "CALM"));
        }
        List<Moment> out = new ArrayList<>();
        picked.forEach((e, reasons) -> out.add(new Moment(reasons, e.path("startSec").asInt(), e.path("endSec").asInt(),
            e.path("zone").asText(null), e.path("snapshotKey").asText(null))));
        out.sort(Comparator.comparingInt(Moment::startSec));
        return out;
    }

    private static void add(Map<JsonNode, Set<String>> picked, JsonNode e, String reason) {
        picked.computeIfAbsent(e, k -> new LinkedHashSet<>()).add(reason);
    }

    private static boolean state(JsonNode e) { return "STATE".equals(e.path("type").asText()); }

    private static boolean calm(JsonNode e) { return MetricsCalculator.CALM.contains(e.path("label").asText()); }

    private static java.util.Optional<JsonNode> first(List<JsonNode> events, java.util.function.Predicate<JsonNode> p) {
        return events.stream().filter(p).findFirst();
    }

    /** 길이가 같으면 먼저 나온 구간. */
    private static java.util.Optional<JsonNode> longest(List<JsonNode> events, java.util.function.Predicate<JsonNode> p) {
        return events.stream().filter(p)
            .reduce((a, b) -> length(b) > length(a) ? b : a);
    }

    private static int length(JsonNode e) { return e.path("endSec").asInt() - e.path("startSec").asInt(); }
}
