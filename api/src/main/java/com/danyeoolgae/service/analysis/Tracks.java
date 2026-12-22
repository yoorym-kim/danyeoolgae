package com.danyeoolgae.service.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 워커 결과의 트랙 단위 처리(P004). */
public final class Tracks {
    /** 화면에 보인 시간은 상태 구간의 합, 처음 보인 시각은 첫 이벤트의 시작이다. */
    public record Summary(int trackId, int visibleSec, int firstSeenSec, String thumbnailKey) {}

    private Tracks() {}

    /** tracks·events·placeStats 어디에든 나온 트랙을 trackId 순으로. */
    public static Map<Integer, Summary> summarize(JsonNode result) {
        Map<Integer, int[]> seen = new TreeMap<>(); // {보인 시간, 첫 시각}
        Map<Integer, String> thumbnails = new TreeMap<>();
        for (String field : new String[] {"tracks", "events", "placeStats"}) {
            for (JsonNode n : result.path(field)) seen.putIfAbsent(n.path("trackId").asInt(), new int[] {0, -1});
        }
        for (JsonNode t : result.path("tracks")) {
            String key = t.path("thumbnailKey").asText(null);
            if (key != null) thumbnails.put(t.path("trackId").asInt(), key);
        }
        for (JsonNode e : result.path("events")) {
            int[] v = seen.get(e.path("trackId").asInt());
            int start = e.path("startSec").asInt();
            if ("STATE".equals(e.path("type").asText())) v[0] += e.path("endSec").asInt() - start;
            if (v[1] < 0 || start < v[1]) v[1] = start;
        }
        Map<Integer, Summary> out = new TreeMap<>();
        seen.forEach((id, v) -> out.put(id, new Summary(id, v[0], Math.max(v[1], 0), thumbnails.get(id))));
        return out;
    }

    /** 지정한 트랙만 모아 한 개체(trackId 0)의 결과로 만든다. */
    public static JsonNode merge(JsonNode result, Set<Integer> trackIds) {
        JsonNodeFactory f = JsonNodeFactory.instance;
        ObjectNode out = f.objectNode();
        double distance = 0, turns = 0;
        for (JsonNode t : result.path("tracks")) {
            if (!trackIds.contains(t.path("trackId").asInt())) continue;
            distance += t.path("distance").asDouble();
            turns += t.path("turns").asDouble();
        }
        out.putArray("tracks").addObject().put("trackId", 0).put("distance", distance).put("turns", turns);
        for (String field : new String[] {"events", "placeStats"}) {
            ArrayNode rows = out.putArray(field);
            for (JsonNode n : result.path(field)) {
                if (trackIds.contains(n.path("trackId").asInt())) rows.add(((ObjectNode) n.deepCopy()).put("trackId", 0));
            }
        }
        return out;
    }
}
