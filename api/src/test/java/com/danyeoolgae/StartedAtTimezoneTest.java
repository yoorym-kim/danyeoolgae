package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.infra.storage.FakeVideoStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.TimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * startedAt은 한국 시각 기준의 시간대 없는 값이다(S001, R006).
 * 서버 시간대를 UTC로, 현재 시각을 2026-03-08(일) 15:30Z = 한국 3월 9일(월) 00:30으로 고정한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StartedAtTimezoneTest {
    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock testClock() { return Clock.fixed(Instant.parse("2026-03-08T15:30:00Z"), ZoneOffset.UTC); }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private TimeZone original;
    private String token;
    private long scene;
    private long pet;

    @BeforeEach
    void serverRunsInUtc() {
        original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @AfterEach
    void restore() { TimeZone.setDefault(original); }

    private JsonNode send(MockHttpServletRequestBuilder req, String json) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return om.readTree(mvc.perform(req).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private void signUp(String email) throws Exception {
        token = null;
        String login = "{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"";
        send(post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        token = send(post("/api/v1/auth/login"), login + "}").at("/data/accessToken").asText();
        scene = send(post("/api/v1/scenes"), "{\"name\":\"거실\"}").at("/data/sceneId").asLong();
        pet = send(post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").at("/data/petId").asLong();
    }

    private JsonNode create(String startedAt) throws Exception {
        String extra = startedAt == null ? "" : ",\"startedAt\":\"" + startedAt + "\"";
        return send(post("/api/v1/sessions"), "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\"" + extra + "}");
    }

    private void analyze(long sid) throws Exception {
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = send(post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").at("/data/uploadId").asText();
        send(post(base + "/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}");
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON)
            .content("{\"idempotencyKey\":\"tz-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":600,"
                + "\"events\":[{\"trackId\":1,\"type\":\"STATE\",\"label\":\"LYING\",\"startSec\":0,\"endSec\":600}]}"));
    }

    @Test
    void S001_defaultStartedAtIsKoreaTimeEvenOnUtcServer() throws Exception {
        signUp("tz1@example.com");
        long sid = create(null).at("/data/sessionId").asLong();
        send(post("/api/v1/sessions/" + sid + "/upload"), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}");
        assertEquals("2026-03-09T00:30:00", send(get("/api/v1/sessions"), null).at("/data/items/0/startedAt").asText());
        assertEquals("2026-03-09T00:30:00", send(get("/api/v1/sessions/" + sid), null).at("/data/startedAt").asText());
    }

    @Test
    void S001_futureStartedAtIsRejectedBeyondFiveMinutes() throws Exception {
        signUp("tz2@example.com");
        JsonNode allowed = create("2026-03-09T00:35:00"); // 기기 시계 오차 5분
        assertEquals("SUCCESS", allowed.path("code").asText());
        assertEquals("INVALID_INPUT", create("2026-03-09T00:35:01").path("code").asText());
        mvc.perform(post("/api/v1/sessions").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\",\"startedAt\":\"2026-03-10T00:00:00\"}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        // 업로드를 시작한 세션만 목록에 나오므로 마지막으로 만든 번호로 확인한다
        assertEquals(allowed.at("/data/sessionId").asLong(), jdbc.queryForObject("select max(id) from sessions", Long.class)); // 거부된 요청은 저장하지 않는다
    }

    @Test
    void S001_startedAtWithTimezoneIsRejected() throws Exception {
        signUp("tz4@example.com");
        // Z를 버리고 받으면 한국 시각으로 읽혀 9시간 어긋난다
        for (String value : new String[] {"2026-03-08T15:30:00Z", "2026-03-08T15:30:00.000Z", "2026-03-09T00:30:00+09:00"}) {
            assertEquals("INVALID_INPUT", create(value).path("code").asText(), value);
        }
        for (String value : new String[] {"2026-03-09T00:30", "2026-03-09T00:30:00", "2026-03-09T00:30:00.000"}) {
            assertEquals("SUCCESS", create(value).path("code").asText(), value);
        }
    }

    @Test
    void R006_recordsAroundMidnightGroupByKoreanDate() throws Exception {
        signUp("tz3@example.com");
        analyze(create("2026-03-08T23:59:00").at("/data/sessionId").asLong()); // 일요일 밤
        analyze(create(null).at("/data/sessionId").asLong());                  // 한국은 월요일 00:30
        String url = "/api/v1/pets/" + pet + "/progress?from=2026-03-01&to=2026-03-15";
        JsonNode day = send(get(url + "&unit=DAY"), null).at("/data/points");
        assertEquals("2026-03-08", day.at("/0/date").asText());
        assertEquals("2026-03-09", day.at("/1/date").asText());
        JsonNode week = send(get(url), null).at("/data/points");
        assertEquals("2026-03-02", week.at("/0/weekStart").asText());
        assertEquals("2026-03-09", week.at("/1/weekStart").asText());
    }

    @Test
    void S001_S006_openApiSaysStartedAtIsKoreaTime() throws Exception {
        JsonNode schemas = send(get("/api/v1/docs"), null).at("/components/schemas");
        org.junit.jupiter.api.Assertions.assertTrue(
            schemas.at("/SessionDetail/required").toString().contains("\"startedAt\""), "SessionDetail.startedAt required");
        for (String name : new String[] {"CreateSession", "Item", "SessionDetail"}) {
            String description = schemas.path(name).at("/properties/startedAt/description").asText();
            org.junit.jupiter.api.Assertions.assertTrue(description.contains("한국 시각 기준, 시간대 없음"), name + ": " + description);
        }
    }
}
