package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.*;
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

/** R008 고양이의 불안지수가 업로드부터 리포트까지 이어지는지. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CatIndexFlowTest {
    private static final String LOGIN_VALUE = "Aa1!" + java.util.UUID.randomUUID();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired com.danyeoolgae.repository.PetRepository pets;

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
        long dog = send(t, post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").path("petId").asLong();
        long household = pets.findById(dog).orElseThrow().getHouseholdId();
        long pet = pets.save(new com.danyeoolgae.entity.Pet(household, "나비", "CAT", null, null, null, null, null, null)).getId(); // 등록은 닫혀 있어 DB에 직접 넣는다
        return new Home(t, scene, pet);
    }

    /** 30분 외출. 숨으면 내내 숨는 곳에서 꼼짝하지 않고, 아니면 반은 소파에 눕고 나머지는 그루밍하거나 걷는다. */
    private long visit(Home h, int day, boolean hiding) throws Exception {
        long sid = send(h.token, post("/api/v1/sessions"), "{\"sceneId\":" + h.scene + ",\"petIds\":[" + h.pet
            + "],\"mode\":\"UPLOAD\",\"startedAt\":\"2026-03-" + String.format("%02d", day) + "T10:00:00\"}").path("sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = send(h.token, post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").path("uploadId").asText();
        send(h.token, post(base + "/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}");
        String api = "/api/v1/internal/sessions/" + sid;
        String events = hiding ? state("LYING", 0, 1800, "숨는 곳") : state("LYING", 0, 900, "소파") + "," + state("GROOMING", 900, 1300, "소파") + "," + state("WALKING", 1300, 1800, "거실");
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        assertEquals(200, mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON)
            .content("{\"idempotencyKey\":\"cat-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":1800,\"tracks\":[{\"trackId\":1,\"distance\":"
                + (hiding ? 0 : 15) + ",\"turns\":3}],\"events\":[" + events + "],\"placeStats\":[]}")).andReturn().getResponse().getStatus());
        return sid;
    }

    private static String state(String label, int from, int to, String zone) {
        return "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"" + label + "\",\"startSec\":" + from + ",\"endSec\":" + to + ",\"zone\":\"" + zone + "\"}";
    }

    private JsonNode report(Home h, long sid) throws Exception { return send(h.token, get("/api/v1/sessions/" + sid + "/report"), null); }

    @Test
    void R008_catIsScoredAgainstItsOwnHabitsFromTheFourthOuting() throws Exception {
        Home h = home("cat1@example.com");
        long first = visit(h, 1, false);
        visit(h, 2, false);
        long fourth = visit(h, 4, true);
        // 앞선 기록이 2개뿐이라 점수를 내지 않는다
        assertTrue(report(h, fourth).path("anxietyIndex").isNull());
        assertTrue(report(h, fourth).path("learning").asBoolean());
        assertEquals("NONE", report(h, fourth).at("/recommendations/0/type").asText());

        // 늦게 올린 앞 외출까지 평소가 3회가 되면 뒤 외출의 점수가 나온다
        visit(h, 3, false);
        JsonNode r = report(h, fourth);
        assertEquals("ANXIOUS", r.path("grade").asText());
        assertFalse(r.path("learning").asBoolean());
        assertEquals(java.util.List.of("restRatio", "hiddenRatio", "activity", "groomingRatio"), r.at("/charts/metrics").findValuesAsText("name"));
        assertEquals(0.5, r.at("/charts/metrics/0/baseline").asDouble());
        assertTrue(report(h, first).path("anxietyIndex").isNull());

        // 절반 넘게 화면에 없었다고 고치면 숨은 것인지 알 수 없어 점수를 내리고, 지우면 돌아온다
        String corrections = "/api/v1/sessions/" + fourth + "/corrections";
        JsonNode gone = send(h.token, put(corrections), "{\"items\":[{\"startSec\":0,\"endSec\":1000,\"actual\":\"ABSENT\"}]}");
        assertEquals("UNKNOWN", gone.at("/after/grade").asText());
        assertEquals(0, report(h, fourth).at("/charts/metrics").size());
        assertEquals("ANXIOUS", send(h.token, put(corrections), "{\"items\":[]}").at("/after/grade").asText());
        assertFalse(send(h.token, get("/api/v1/sessions/" + fourth + "/corrections"), null).path("chatAvailable").asBoolean());
        assertEquals(400, status(h, post("/api/v1/pets"), "{\"name\":\"치즈\",\"species\":\"CAT\"}")); // 등록은 아직 열지 않는다
    }

    private int status(Home h, MockHttpServletRequestBuilder req, String json) throws Exception {
        return mvc.perform(req.header("Authorization", "Bearer " + h.token).contentType(MediaType.APPLICATION_JSON).content(json)).andReturn().getResponse().getStatus();
    }
}
