package com.danyeoolgae.service.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 보호자가 고친 구간을 분석 결과에 덧씌운다. 지표, 근거 장면, 시간순 상태가 모두 {@link #apply}가 돌려준 결과를 쓴다.
 * 받은 결과는 바꾸지 않는다.
 */
public final class Corrections {
    public static final int MAX = 20;

    @Schema(description = "실제로 한 일. REST 편히 쉼, MOVE 그냥 움직임(물 마시기, 놀이), PACING 서성임, ABSENT 화면에 없었거나 다른 동물·사람")
    public enum Actual { REST, MOVE, PACING, ABSENT }

    /** 0 <= startSec < endSec <= 영상 길이. */
    public record Correction(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull Integer startSec,
                             @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull Integer endSec,
                             @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull Actual actual) {
        boolean overlaps(Correction o) { return startSec < o.endSec && o.startSec < endSec; }
    }

    private Corrections() {}

    /** 시작 순으로 정렬하고, 규칙에 맞지 않거나 앞의 것과 겹치는 구간은 뺀다. */
    public static List<Correction> valid(List<Correction> items, int durationSec) {
        List<Correction> out = new ArrayList<>();
        for (Correction c : items) {
            if (c == null || c.startSec() == null || c.endSec() == null || c.actual() == null) continue;
            if (c.startSec() < 0 || c.startSec() >= c.endSec() || c.endSec() > durationSec) continue;
            if (out.size() < MAX && out.stream().noneMatch(c::overlaps)) out.add(c);
        }
        out.sort(Comparator.comparing(Correction::startSec));
        return out;
    }

    /**
     * 고친 구간의 원래 상태를 지우고 보호자가 말한 상태를 넣는다.
     * 이동량은 영상 전체의 합이라, 움직인 시간에 고르게 나뉜 것으로 보고 고친 만큼 빼거나 더한다.
     *
     * @param result 한 아이의 결과. 트랙이 여럿이면 지표 계산과 같이 가장 오래 보인 트랙만 남긴다
     */
    public static JsonNode apply(JsonNode result, List<Correction> corrections, int durationSec) {
        List<Correction> cs = corrections.stream().filter(c -> c.startSec() < durationSec) // 다시 분석한 영상 길이가 조금 짧아질 수 있다
            .map(c -> new Correction(c.startSec(), Math.min(c.endSec(), durationSec), c.actual())).toList();
        if (cs.isEmpty()) return result;
        Integer track = MetricsCalculator.primaryTrack(result.path("events"));
        ObjectNode out = (ObjectNode) Tracks.merge(result, track == null ? Tracks.summarize(result).keySet() : Set.of(track));
        List<ObjectNode> before = new ArrayList<>();
        for (JsonNode e : out.path("events")) before.add((ObjectNode) e);

        ArrayNode events = out.putArray("events");
        for (ObjectNode e : before) {
            if (state(e)) cut(e, cs).forEach(events::add);
            // 신호 하나는 쪼갤 수 없다. 절반 넘게 고쳤으면 그 신호도 고친 것으로 본다
            else if (2 * cs.stream().mapToInt(c -> overlap(e, c)).sum() < length(e)) events.add(e);
        }
        for (Correction c : cs) if (c.actual() != Actual.ABSENT) events.add(event(c, before));

        move((ObjectNode) out.path("tracks").get(0), before, cs);
        stay(out, before, cs, durationSec);
        return out;
    }

    /** 고친 구간을 뺀 나머지 조각들. 캡처는 원래 구간의 가운데를 찍은 것이라 그 시각이 남은 조각에만 둔다. */
    private static List<ObjectNode> cut(ObjectNode e, List<Correction> cs) {
        int start = start(e), end = end(e), middle = (start + end) / 2;
        List<ObjectNode> pieces = new ArrayList<>();
        int from = start;
        for (Correction c : cs) {
            if (overlap(e, c) == 0) continue;
            if (c.startSec() > from) pieces.add(piece(e, from, c.startSec(), middle));
            from = c.endSec();
        }
        if (from == start) return List.of(e);
        if (from < end) pieces.add(piece(e, from, end, middle));
        return pieces;
    }

    private static ObjectNode piece(ObjectNode e, int from, int to, int middle) {
        ObjectNode p = e.deepCopy().put("startSec", from).put("endSec", to);
        if (middle < from || middle >= to) p.remove("snapshotKey");
        return p;
    }

    /** 있던 자리는 원래 결과에서 가장 오래 머문 구역으로 본다. 문 앞에서 그냥 움직인 것은 기다린 것이 아니므로 구역을 적지 않는다. */
    private static ObjectNode event(Correction c, List<ObjectNode> before) {
        ObjectNode e = JsonNodeFactory.instance.objectNode().put("trackId", 0).put("type", "STATE")
            .put("label", switch (c.actual()) { case REST -> "LYING"; case MOVE -> "WALKING"; default -> "PACING"; })
            .put("startSec", c.startSec()).put("endSec", c.endSec());
        Map<String, Integer> zones = new HashMap<>();
        for (ObjectNode o : before) {
            String zone = o.path("zone").asText(null);
            if (state(o) && zone != null && overlap(o, c) > 0) zones.merge(zone, overlap(o, c), Integer::sum);
        }
        zones.entrySet().stream().max(Map.Entry.<String, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
            .map(Map.Entry::getKey).filter(z -> c.actual() != Actual.MOVE || !MetricsCalculator.isDoorZone(z)).ifPresent(z -> e.put("zone", z));
        return e;
    }

    /** 서성임 점수의 재료(이동량, 방향 전환). 서성임이 아니라고 한 만큼 빼고, 새로 서성임이라고 한 시간은 기준값만큼 더한다. */
    private static void move(ObjectNode track, List<ObjectNode> before, List<Correction> cs) {
        boolean moving = before.stream().anyMatch(Corrections::moving);
        double total = 0, removed = 0, added = 0;
        for (ObjectNode e : before) if (state(e) && (!moving || moving(e))) total += length(e);
        for (Correction c : cs) {
            int kept = 0; // 이미 서성임이던 시간
            for (ObjectNode e : before) {
                if (!state(e)) continue;
                boolean same = c.actual() == Actual.PACING && "PACING".equals(e.path("label").asText());
                if (same) kept += overlap(e, c);
                else if (!moving || moving(e)) removed += overlap(e, c);
            }
            if (c.actual() == Actual.PACING) added += Math.max(0, c.endSec() - c.startSec() - kept) / 60.0;
        }
        double left = total == 0 ? 1 : Math.max(0, total - removed) / total;
        track.put("distance", track.path("distance").asDouble() * left + added * MetricsCalculator.REF_DISTANCE_PER_MIN);
        track.put("turns", track.path("turns").asDouble() * left + added * MetricsCalculator.REF_TURNS_PER_MIN);
    }

    /** 구역 체류는 위치라서 행동을 고쳐도 그대로 두고, 화면에 없었다고 한 시간만 뺀다. */
    private static void stay(ObjectNode out, List<ObjectNode> before, List<Correction> cs, int durationSec) {
        if (MetricsCalculator.visibleSec(out, durationSec) == 0) {
            out.putArray("placeStats");
            return;
        }
        Map<String, Integer> gone = new HashMap<>();
        for (Correction c : cs) {
            if (c.actual() != Actual.ABSENT) continue;
            for (ObjectNode e : before) {
                String zone = e.path("zone").asText(null);
                if (state(e) && zone != null) gone.merge(zone, overlap(e, c), Integer::sum);
            }
        }
        for (JsonNode p : out.path("placeStats")) {
            String zone = p.path("zone").asText();
            int seconds = p.path("seconds").asInt(), minus = Math.min(seconds, gone.getOrDefault(zone, 0));
            gone.computeIfPresent(zone, (z, left) -> left - minus);
            ((ObjectNode) p).put("seconds", seconds - minus);
        }
    }

    private static boolean state(JsonNode e) { return "STATE".equals(e.path("type").asText()); }
    private static boolean moving(JsonNode e) { return state(e) && Set.of("WALKING", "PACING").contains(e.path("label").asText()); }
    private static int start(JsonNode e) { return e.path("startSec").asInt(); }
    private static int end(JsonNode e) { return e.path("endSec").asInt(); }
    private static int length(JsonNode e) { return end(e) - start(e); }
    private static int overlap(JsonNode e, Correction c) { return Math.max(0, Math.min(end(e), c.endSec()) - Math.max(start(e), c.startSec())); }
}
