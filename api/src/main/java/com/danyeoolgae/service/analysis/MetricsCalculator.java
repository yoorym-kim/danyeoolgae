package com.danyeoolgae.service.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 워커 분석 결과(JSON)에서 세션 지표를 계산한다. 순수 계산이라 DB 없이 테스트한다.
 *
 * 입력 형식:
 *  - durationSec: 영상 길이(초)
 *  - tracks[]: {trackId, distance(정규화 프레임 단위 이동 총거리), turns(방향 전환 횟수)}
 *  - events[]: {trackId, type: STATE|ABNORMAL, label(STATE일 때 LYING|SITTING|GROOMING|STANDING|STILL|WALKING|PACING), startSec, endSec, zone?}
 *  - placeStats[]: {trackId, zone, seconds}
 *
 * 아래 상수는 제안값이며 자체 영상으로 보정해야 한다.
 */
public final class MetricsCalculator {
    static final int CALM_MIN_SEC = 300;          // 안정 상태가 이만큼 이어지면 "안정"
    static final int DOOR_STAY_MIN_SEC = 60;      // 문 구역에서 이만큼 안정 없이 머물면 불안 행동의 시작
    static final double REF_DISTANCE_PER_MIN = 1.0;
    static final double REF_TURNS_PER_MIN = 2.0;
    static final Set<String> CALM = Set.of("LYING", "SITTING");

    public static final String DOG = "DOG", CAT = "CAT";

    private MetricsCalculator() {}

    public static boolean isDoorZone(String zone) {
        return zone != null && (zone.contains("현관") || zone.contains("문"));
    }

    /** 숨는 곳. 고양이는 여기서 가만히 있는 것을 쉰 것으로 보지 않는다. */
    public static boolean isHidingZone(String zone) { return zone != null && zone.contains("숨"); }

    /** 종마다 다른 안정 상태. 고양이는 숨는 곳 밖에서 눕기, 앉기, 그루밍만 본다(docs/cat-signals.md). */
    static boolean isCalm(JsonNode e, String species) {
        if (!CAT.equals(species)) return isCalm(e);
        String label = e.path("label").asText();
        return (CALM.contains(label) || "GROOMING".equals(label)) && !isHidingZone(e.path("zone").asText(null));
    }

    /** 안정으로 보는 상태. 자세를 모르는 STILL(움직임 적음)은 문 구역 밖에서만 안정으로 본다(문 앞에 서서 기다리는 것일 수 있다). */
    static boolean isCalm(JsonNode e) {
        String label = e.path("label").asText();
        return CALM.contains(label) || ("STILL".equals(label) && !isDoorZone(e.path("zone").asText(null)));
    }

    /** 분석할 개체: 상태 이벤트 시간이 가장 긴 트랙(한 마리 영상 기준). 이벤트가 없으면 null. */
    static Integer primaryTrack(JsonNode events) {
        Map<Integer, Integer> total = new LinkedHashMap<>();
        for (JsonNode e : events) {
            if (!"STATE".equals(e.path("type").asText())) continue;
            total.merge(e.path("trackId").asInt(), e.path("endSec").asInt() - e.path("startSec").asInt(), Integer::sum);
        }
        return total.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    public static boolean hasData(JsonNode result) {
        return primaryTrack(result.path("events")) != null;
    }

    /** 분석할 개체가 화면에 보인 시간(초). 워커는 보이는 모든 구간을 STATE로 보낸다. 합친 트랙은 겹칠 수 있어 영상 길이를 넘지 않게 한다. */
    public static int visibleSec(JsonNode result, int durationSec) {
        return Math.min(durationSec, eventsOfPrimary(result.path("events")).stream().filter(e -> "STATE".equals(e.path("type").asText()))
            .mapToInt(e -> e.path("endSec").asInt() - e.path("startSec").asInt()).sum());
    }

    /** 분석할 개체의 이벤트를 시작 시각 순으로. */
    static List<JsonNode> eventsOfPrimary(JsonNode events) {
        Integer track = primaryTrack(events);
        List<JsonNode> mine = new ArrayList<>();
        for (JsonNode e : events) if (track != null && e.path("trackId").asInt() == track) mine.add(e);
        mine.sort(Comparator.comparingInt(e -> e.path("startSec").asInt()));
        return mine;
    }

    public static Features compute(JsonNode result, int durationSec) { return compute(result, durationSec, DOG); }

    public static Features compute(JsonNode result, int durationSec, String species) {
        JsonNode events = result.path("events");
        Integer track = primaryTrack(events);
        List<JsonNode> mine = eventsOfPrimary(events);

        Integer calmAfter = firstCalm(mine, species);
        // 서성임과 문 앞 시간이 고양이의 불안 신호라는 근거를 찾지 못해 시작 시각을 정하지 않는다
        Integer onset = CAT.equals(species) ? null : firstOnset(mine);

        Map<String, Integer> zoneStay = new LinkedHashMap<>();
        for (JsonNode p : result.path("placeStats")) {
            if (track != null && p.path("trackId").asInt() != track) continue;
            zoneStay.merge(p.path("zone").asText(), p.path("seconds").asInt(), Integer::sum);
        }
        int door = zoneStay.entrySet().stream().filter(z -> isDoorZone(z.getKey())).mapToInt(Map.Entry::getValue).sum();
        double doorRatio = Math.min(1.0, (double) door / durationSec);

        double distance = 0, turns = 0;
        for (JsonNode t : result.path("tracks")) {
            if (track != null && t.path("trackId").asInt() == track) {
                distance = t.path("distance").asDouble();
                turns = t.path("turns").asDouble();
            }
        }
        double minutes = Math.max(durationSec / 60.0, 1e-9);
        double pacing = Math.min(1.0, 0.5 * (distance / minutes) / REF_DISTANCE_PER_MIN + 0.5 * (turns / minutes) / REF_TURNS_PER_MIN);
        return new Features(durationSec, calmAfter, onset, doorRatio, pacing, zoneStay);
    }

    /** 안정 상태가 CALM_MIN_SEC 이상 이어지기 시작한 시각(초). 끊김이 1초 이하면 이어진 것으로 본다. */
    static Integer firstCalm(List<JsonNode> events, String species) {
        Integer start = null;
        int end = 0;
        for (JsonNode e : events) {
            if (!"STATE".equals(e.path("type").asText())) continue;
            boolean calm = isCalm(e, species);
            int s = e.path("startSec").asInt(), f = e.path("endSec").asInt();
            if (calm && start != null && s - end <= 1) {
                end = f;
            } else if (calm) {
                start = s;
                end = f;
            } else {
                start = null;
            }
            if (start != null && end - start >= CALM_MIN_SEC) return start;
        }
        return null;
    }

    /** 서성임, 이상행동, 문 구역에서의 안정 없는 장시간 체류 중 가장 이른 시각(초). */
    private static Integer firstOnset(List<JsonNode> events) {
        return events.stream().filter(MetricsCalculator::isOnset).map(e -> e.path("startSec").asInt()).findFirst().orElse(null);
    }

    static boolean isOnset(JsonNode e) {
        String type = e.path("type").asText();
        String label = e.path("label").asText();
        return "ABNORMAL".equals(type)
            || ("STATE".equals(type) && "PACING".equals(label))
            || ("STATE".equals(type) && !isCalm(e) && isDoorZone(e.path("zone").asText(null))
                && e.path("endSec").asInt() - e.path("startSec").asInt() >= DOOR_STAY_MIN_SEC);
    }
}
