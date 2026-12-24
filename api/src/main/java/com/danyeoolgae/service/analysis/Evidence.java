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
     * REST 가장 오래 편안히 있음, ACTIVE 가장 오래 움직임은 위 장면이 적을 때만 채운다. 별일 없던 외출도 무엇을 보고 판단했는지 보여 주기 위해서다.
     * 한 구간이 여러 이유가 될 수 있다.
     */
    public record Moment(Set<String> reasons, int startSec, int endSec, String zone, String snapshotKey) {}

    /** 이보다 적게 골랐으면 REST, ACTIVE로 채운다(제안값). */
    private static final int ENOUGH = 3;

    private Evidence() {}

    /** 한 개체의 결과에서 고른 구간을 시작 시각 순으로. 행동이 없으면 비어 있다. */
    public static List<Moment> pick(JsonNode result) { return pick(result, MetricsCalculator.DOG); }

    /** 고양이는 문 앞에 머문 것과 서성임을 불안 신호로 보지 않으므로 ONSET과 DOOR를 고르지 않는다. */
    public static List<Moment> pick(JsonNode result, String species) {
        boolean cat = MetricsCalculator.CAT.equals(species);
        List<JsonNode> events = MetricsCalculator.eventsOfPrimary(result.path("events"));
        Map<JsonNode, Set<String>> picked = new LinkedHashMap<>();
        if (!cat) first(events, MetricsCalculator::isOnset).ifPresent(e -> add(picked, e, "ONSET"));
        if (!cat) longest(events, e -> state(e) && !MetricsCalculator.isCalm(e) && MetricsCalculator.isDoorZone(e.path("zone").asText(null)))
            .ifPresent(e -> add(picked, e, "DOOR"));
        longest(events, e -> state(e) && "PACING".equals(e.path("label").asText())).ifPresent(e -> add(picked, e, "PACING"));
        first(events, e -> "ABNORMAL".equals(e.path("type").asText())).ifPresent(e -> add(picked, e, "ABNORMAL"));
        Integer calmAt = MetricsCalculator.firstCalm(events, species);
        if (calmAt != null) {
            first(events, e -> state(e) && MetricsCalculator.isCalm(e, species) && e.path("startSec").asInt() == calmAt).ifPresent(e -> add(picked, e, "CALM"));
        }
        fill(picked, events, e -> MetricsCalculator.isCalm(e, species), "REST");
        fill(picked, events, e -> Set.of("WALKING", "PACING").contains(e.path("label").asText()), "ACTIVE");
        List<Moment> out = new ArrayList<>();
        picked.forEach((e, reasons) -> out.add(new Moment(reasons, e.path("startSec").asInt(), e.path("endSec").asInt(),
            e.path("zone").asText(null), e.path("snapshotKey").asText(null))));
        out.sort(Comparator.comparingInt(Moment::startSec));
        return out;
    }

    /** 더보기 목록의 장면. kind는 상태(REST, MOVE, PACING, WAIT)이거나 평소와 다른 행동 ABNORMAL이고, reasons는 pick이 고른 이유다(없으면 비어 있다). */
    public record Scene(String kind, Set<String> reasons, int startSec, int endSec, String zone, String snapshotKey) {}

    /** 이보다 짧은 쉼과 움직임은 목록에 넣지 않는다(제안값). 불안 신호와 pick이 고른 장면은 짧아도 넣는다. */
    static final int MIN_SCENE_SEC = 30;

    /** 주요 장면을 시작 시각 순으로 최대 max개. 영상이 길어 넘치면 pick이 고른 장면, 불안 신호, 긴 장면 순으로 남긴다. */
    public static List<Scene> scenes(JsonNode result, String species, int max) {
        boolean cat = MetricsCalculator.CAT.equals(species);
        List<Moment> picked = pick(result, species);
        List<Scene> out = new ArrayList<>();
        Set<Scene> signals = new java.util.HashSet<>();
        for (JsonNode e : MetricsCalculator.eventsOfPrimary(result.path("events"))) {
            boolean abnormal = "ABNORMAL".equals(e.path("type").asText());
            if (!abnormal && !state(e)) continue;
            int start = e.path("startSec").asInt(), end = e.path("endSec").asInt();
            String zone = e.path("zone").asText(null), key = e.path("snapshotKey").asText(null);
            Set<String> reasons = picked.stream().filter(m -> m.startSec() == start && m.endSec() == end && m.reasons().contains("ABNORMAL") == abnormal)
                .findFirst().map(Moment::reasons).orElse(Set.of());
            Scene scene = new Scene(abnormal ? "ABNORMAL" : kind(e, species), reasons, start, end, zone, key);
            boolean signal = abnormal || !cat && MetricsCalculator.isOnset(e);
            if (reasons.isEmpty() && !signal && length(e) < MIN_SCENE_SEC) continue;
            if (signal) signals.add(scene);
            out.add(scene);
        }
        return out.stream().sorted(Comparator.comparing((Scene s) -> s.reasons().isEmpty()).thenComparing(s -> !signals.contains(s))
                .thenComparing(s -> s.startSec() - s.endSec())).limit(max)
            .sorted(Comparator.comparingInt(Scene::startSec)).toList();
    }

    private static String kind(JsonNode e, String species) {
        String label = e.path("label").asText();
        return "PACING".equals(label) ? "PACING" : "WALKING".equals(label) ? "MOVE" : MetricsCalculator.isCalm(e, species) ? "REST" : "WAIT";
    }

    /** 시간 순서로 본 상태. REST 편안히 있음, MOVE 걸어 다님, PACING 서성임, WAIT 서 있거나 문 앞에 머묾. 안 보인 시간은 비어 있다. */
    public record Span(String kind, int startSec, int endSec) {}

    /** 같은 상태가 이어지면 하나로 합친다. */
    public static List<Span> timeline(JsonNode result) { return timeline(result, MetricsCalculator.DOG); }

    public static List<Span> timeline(JsonNode result, String species) {
        List<Span> out = new ArrayList<>();
        for (JsonNode e : MetricsCalculator.eventsOfPrimary(result.path("events"))) {
            if (!state(e)) continue;
            String kind = kind(e, species);
            int start = e.path("startSec").asInt(), end = e.path("endSec").asInt();
            Span last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && last.kind().equals(kind) && start - last.endSec() <= 1) {
                out.set(out.size() - 1, new Span(kind, last.startSec(), Math.max(last.endSec(), end)));
            } else {
                out.add(new Span(kind, start, end));
            }
        }
        return out;
    }

    /** 안 보인 구간과 바로 앞에 있던 구역. 구역 밖이었으면 zone이 null이다. */
    public record Unseen(int startSec, int endSec, String zone) {}

    /** 이보다 짧게 안 보인 것은 잠깐 놓친 것으로 보고 적지 않는다(제안값). */
    static final int MIN_UNSEEN_SEC = 10;

    /**
     * 보이던 아이가 사라지면 다시 보일 때까지(끝까지 안 보이면 영상이 끝날 때까지) 마지막으로 보인 곳에 있었다고 추정한다.
     * 한 번도 보이기 전은 알 수 없으므로 넣지 않는다. 확인한 사실이 아니라서 지표, 등급, 알림에는 쓰지 않는다.
     */
    public static List<Unseen> unseen(JsonNode result, int durationSec) {
        List<Unseen> out = new ArrayList<>();
        String zone = null;
        int seenUntil = -1;
        for (JsonNode e : MetricsCalculator.eventsOfPrimary(result.path("events"))) {
            if (!state(e)) continue;
            int start = e.path("startSec").asInt(), end = e.path("endSec").asInt();
            if (seenUntil >= 0 && start - seenUntil >= MIN_UNSEEN_SEC) out.add(new Unseen(seenUntil, start, zone));
            if (end >= seenUntil) {
                seenUntil = end;
                zone = e.path("zone").asText(null);
            }
        }
        if (seenUntil >= 0 && durationSec - seenUntil >= MIN_UNSEEN_SEC) out.add(new Unseen(seenUntil, durationSec, zone));
        return out;
    }

    private static void add(Map<JsonNode, Set<String>> picked, JsonNode e, String reason) {
        picked.computeIfAbsent(e, k -> new LinkedHashSet<>()).add(reason);
    }

    private static boolean state(JsonNode e) { return "STATE".equals(e.path("type").asText()); }

    private static void fill(Map<JsonNode, Set<String>> picked, List<JsonNode> events, java.util.function.Predicate<JsonNode> p, String reason) {
        if (picked.size() >= ENOUGH) return;
        longest(events, e -> state(e) && p.test(e) && !picked.containsKey(e)).ifPresent(e -> add(picked, e, reason));
    }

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
