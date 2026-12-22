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

/** R004 R009: '이전 기록'은 올린 순서가 아니라 외출 시작 시각(같으면 id) 순이다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PreviousSessionOrderTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;

    private record Home(String token, long scene, long pet) {}

    private JsonNode send(String token, MockHttpServletRequestBuilder req, String json) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return om.readTree(mvc.perform(req).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).path("data");
    }

    private Home home(String email) throws Exception {
        String login = "{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"";
        send(null, post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        String t = send(null, post("/api/v1/auth/login"), login + "}").path("accessToken").asText();
        long scene = send(t, post("/api/v1/scenes"), "{\"name\":\"거실\"}").path("sceneId").asLong();
        long pet = send(t, post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").path("petId").asLong();
        return new Home(t, scene, pet);
    }

    /** 3월 day일 10시에 시작한 30분 외출을 올리고 분석까지 끝낸다. calm초 뒤에 눕는다. */
    private long visit(Home h, int day, int calm) throws Exception {
        long sid = send(h.token, post("/api/v1/sessions"), "{\"sceneId\":" + h.scene + ",\"petIds\":[" + h.pet
            + "],\"mode\":\"UPLOAD\",\"startedAt\":\"2026-03-" + String.format("%02d", day) + "T10:00:00\"}").path("sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = send(h.token, post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").path("uploadId").asText();
        send(h.token, post(base + "/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}");
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        assertEquals(200, mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"idempotencyKey\":\"po-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":1800,"
                + "\"tracks\":[{\"trackId\":1,\"distance\":1,\"turns\":1}],\"events\":["
                + "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"WALKING\",\"startSec\":0,\"endSec\":" + calm + ",\"zone\":\"거실\"},"
                + "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"LYING\",\"startSec\":" + calm + ",\"endSec\":1800,\"zone\":\"러그\"}],"
                + "\"placeStats\":[{\"trackId\":1,\"zone\":\"러그\",\"seconds\":" + (1800 - calm) + "}]}")).andReturn().getResponse().getStatus());
        return sid;
    }

    private JsonNode report(Home h, long sid) throws Exception {
        return send(h.token, get("/api/v1/sessions/" + sid + "/report"), null);
    }

    @Test
    void R004_lateUploadOfOldVisitDoesNotUseLaterVisitsAsBaseline() throws Exception {
        Home h = home("po1@example.com");
        for (int day = 10; day <= 12; day++) visit(h, day, 100);
        long old = visit(h, 1, 100);
        JsonNode r = report(h, old);
        assertTrue(r.path("learning").asBoolean());
        assertTrue(r.at("/comparison/previousSessionId").isNull());
        // 시각상 네 번째인 외출은 앞의 세 번(1·10·11일)으로 기준선을 만든다
        assertEquals(false, report(h, visit(h, 13, 100)).path("learning").asBoolean());
    }

    @Test
    void R009_comparisonUsesTheVisitRightBeforeByStartedAtThenId() throws Exception {
        Home h = home("po2@example.com");
        long first = visit(h, 1, 100);
        long last = visit(h, 20, 100);
        long middle = visit(h, 10, 100);
        assertEquals(first, report(h, middle).at("/comparison/previousSessionId").asLong());
        assertEquals(middle, report(h, last).at("/comparison/previousSessionId").asLong());
        long sameAsMiddle = visit(h, 10, 100);
        assertEquals(middle, report(h, sameAsMiddle).at("/comparison/previousSessionId").asLong());
        assertEquals(sameAsMiddle, report(h, last).at("/comparison/previousSessionId").asLong());
    }

    /** 안정 연속 횟수도 시각 순이다. 나중에 올린 옛 외출은 뒤 외출의 연속에 끼지 않고, 앞에 놓인다. */
    @Test
    void R009_stableStreakFollowsStartedAt() throws Exception {
        Home h = home("po3@example.com");
        long newest = visit(h, 20, 100);
        visit(h, 1, 100);
        visit(h, 2, 100);
        assertEquals("EXTEND", send(h.token, get("/api/v1/sessions/" + newest + "/summary"), null).at("/suggestion/type").asText());
    }
}
