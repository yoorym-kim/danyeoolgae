package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.infra.storage.FakeVideoStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** R007 다음 외출 제안과 아이마다 다른 규칙. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SuggestionTest {
    private static final String LOGIN_VALUE = "Aa1!" + java.util.UUID.randomUUID();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;

    private record Home(String token, long scene, long pet) {}

    private JsonNode send(String token, MockHttpServletRequestBuilder req, String json) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return om.readTree(mvc.perform(req).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).path("data");
    }

    private Home home(String email) throws Exception {
        String login = "{\"email\":\"" + email + "\",\"password\":\"" + LOGIN_VALUE + "\"";
        send(null, post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        String t = send(null, post("/api/v1/auth/login"), login + "}").path("accessToken").asText();
        long scene = send(t, post("/api/v1/scenes"), "{\"name\":\"거실\"}").path("sceneId").asLong();
        long pet = send(t, post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").path("petId").asLong();
        return new Home(t, scene, pet);
    }

    /** minutes분짜리 외출. 불안이면 내내 문 앞에서 서성인다. */
    private long visit(Home h, int day, int minutes, boolean anxious) throws Exception {
        int end = minutes * 60;
        long sid = send(h.token, post("/api/v1/sessions"), "{\"sceneId\":" + h.scene + ",\"petIds\":[" + h.pet
            + "],\"mode\":\"UPLOAD\",\"startedAt\":\"2026-03-" + String.format("%02d", day) + "T10:00:00\"}").path("sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = send(h.token, post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").path("uploadId").asText();
        send(h.token, post(base + "/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}");
        String api = "/api/v1/internal/sessions/" + sid, zone = anxious ? "현관" : "러그";
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        assertEquals(200, mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"idempotencyKey\":\"su-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":" + end
                + ",\"tracks\":[{\"trackId\":1,\"distance\":" + (anxious ? 500 : 1) + ",\"turns\":" + (anxious ? 900 : 1) + "}],\"events\":["
                + "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"" + (anxious ? "PACING" : "LYING") + "\",\"startSec\":0,\"endSec\":" + end + ",\"zone\":\"" + zone + "\"}],"
                + "\"placeStats\":[{\"trackId\":1,\"zone\":\"" + zone + "\",\"seconds\":" + end + "}]}")).andReturn().getResponse().getStatus());
        return sid;
    }

    private int status(Home h, MockHttpServletRequestBuilder req, String json) throws Exception {
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req.header("Authorization", "Bearer " + h.token)).andReturn().getResponse().getStatus();
    }

    private JsonNode suggestion(Home h) throws Exception {
        return send(h.token, get("/api/v1/pets/" + h.pet + "/suggestion"), null);
    }

    @Test
    void R007_waitsForThreeRecordsThenExtendsByTheRule() throws Exception {
        Home h = home("su1@example.com");
        String rule = "/api/v1/pets/" + h.pet + "/training-rule";
        assertEquals(om.readTree("{\"consecutiveSuccess\":3,\"increaseMinutes\":5,\"updatedAt\":null}"), send(h.token, get(rule), null));
        visit(h, 1, 20, false);
        long second = visit(h, 2, 20, false);
        assertEquals(409, status(h, get("/api/v1/pets/" + h.pet + "/suggestion"), null));

        // 기준을 1회로 낮춰도 기록 3개가 쌓이기 전에는 늘리라고 하지 않는다
        JsonNode changed = send(h.token, put(rule), "{\"consecutiveSuccess\":1,\"increaseMinutes\":10}");
        assertEquals(10, changed.path("increaseMinutes").asInt());
        assertTrue(changed.path("updatedAt").isTextual());
        assertEquals("KEEP", send(h.token, get("/api/v1/sessions/" + second + "/report"), null).at("/recommendations/0/type").asText());

        long third = visit(h, 3, 20, false);
        assertEquals("EXTEND", suggestion(h).path("type").asText());
        assertEquals(30, suggestion(h).path("plannedMinutes").asInt());
        // 리포트와 아이 화면이 같은 시간을 말한다
        assertEquals(30, send(h.token, get("/api/v1/sessions/" + third + "/report"), null).at("/recommendations/0/plannedMinutes").asInt());

        send(h.token, put(rule), "{\"consecutiveSuccess\":4,\"increaseMinutes\":10}");
        assertEquals("KEEP", suggestion(h).path("type").asText());
        assertEquals(20, suggestion(h).path("plannedMinutes").asInt());
    }

    @Test
    void R007_stepsBackToTheLastShorterStableOuting() throws Exception {
        Home h = home("su2@example.com");
        visit(h, 1, 15, false);
        visit(h, 2, 20, false);
        visit(h, 3, 30, false);
        visit(h, 4, 30, true);
        assertEquals("STEP_BACK", suggestion(h).path("type").asText());
        assertEquals(20, suggestion(h).path("plannedMinutes").asInt());
        // 더 짧은 안정 기록이 없으면 한 단계만큼 줄인다
        Home none = home("su5@example.com");
        for (int day = 1; day <= 3; day++) visit(none, day, 30, false);
        visit(none, 4, 12, true);
        assertEquals(7, suggestion(none).path("plannedMinutes").asInt());
    }

    @Test
    void R007_checksValuesAndOwnership() throws Exception {
        Home h = home("su3@example.com"), other = home("su4@example.com");
        String rule = "/api/v1/pets/" + h.pet + "/training-rule";
        for (String bad : new String[] {"{\"consecutiveSuccess\":0,\"increaseMinutes\":5}", "{\"consecutiveSuccess\":11,\"increaseMinutes\":5}",
            "{\"consecutiveSuccess\":3,\"increaseMinutes\":31}", "{\"consecutiveSuccess\":3}"}) {
            assertEquals(400, status(h, put(rule), bad));
        }
        assertEquals(404, status(other, get(rule), null));
        assertEquals(404, status(other, put(rule), "{\"consecutiveSuccess\":3,\"increaseMinutes\":5}"));
        assertEquals(404, status(other, get("/api/v1/pets/" + h.pet + "/suggestion"), null));
    }
}
