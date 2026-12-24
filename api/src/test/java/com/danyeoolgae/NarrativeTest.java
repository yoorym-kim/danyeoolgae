package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.infra.ai.FakeReportWriter;
import com.danyeoolgae.infra.storage.FakeVideoStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** R009 쉬운 설명: 보내는 값, 저장, 버리는 조건, 하루 한도. 하루 한도를 메모리에서 세므로 컨텍스트를 따로 쓴다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class NarrativeTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired FakeReportWriter writer;

    private static int users;
    private String token;
    private long scene, pet;

    private record Reply(int status, JsonNode json) {}

    private Reply call(MockHttpServletRequestBuilder req, String json) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        var res = mvc.perform(req).andReturn().getResponse();
        return new Reply(res.getStatus(), om.readTree(res.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)));
    }

    @BeforeEach
    void signUp() throws Exception {
        token = null;
        String login = "{\"email\":\"nr" + users++ + "@example.com\",\"password\":\"Passw0rd!\"";
        call(post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        token = call(post("/api/v1/auth/login"), login + "}").json.at("/data/accessToken").asText();
        scene = call(post("/api/v1/scenes"), "{\"name\":\"거실\"}").json.at("/data/sceneId").asLong();
        pet = call(post("/api/v1/pets"), "{\"name\":\"콩\",\"species\":\"DOG\"}").json.at("/data/petId").asLong();
    }

    /** 125초 뒤 눕고 비밀방에 300초 머문 10분 영상. events가 비면 행동을 인식하지 못한 기록이다. */
    private String analyzed(String startedAt, boolean recognized) throws Exception {
        long sid = call(post("/api/v1/sessions"), "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\",\"startedAt\":\"" + startedAt + "\"}")
            .json.at("/data/sessionId").asLong();
        String base = "/api/v1/sessions/" + sid;
        String uploadId = call(post(base + "/upload"), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").json.at("/data/uploadId").asText();
        call(post(base + "/upload/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}");
        String events = !recognized ? "" : "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"WALKING\",\"startSec\":0,\"endSec\":125},"
            + "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"LYING\",\"startSec\":125,\"endSec\":600}";
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON)
            .content("{\"idempotencyKey\":\"nr-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":600,\"events\":[" + events
                + "],\"placeStats\":[{\"trackId\":1,\"zone\":\"비밀방\",\"seconds\":300}]}"));
        return base + "/narrative";
    }

    @Test
    void R009_sendsOnlyNumbersAndSymbolsThenRestoresNamesAndReuses() throws Exception {
        analyzed("2026-03-03T10:00:00", true);
        String url = analyzed("2026-03-04T10:00:00", true);
        assertEquals("{\"available\":true,\"text\":null}", call(get(url), null).json.path("data").toString());
        assertTrue(writer.received.isEmpty()); // 보기만 해서는 보내지 않는다

        writer.replies.add("{아이}는 2분 5초 만에 편안해졌고 {구역1}로 가서 5분을 보냈어요. {아이}가 {구역1}에서 쉬었어요.");
        String text = call(post(url), null).json.at("/data/text").asText();
        assertEquals("콩은 2분 5초 만에 편안해졌고 비밀방으로 가서 5분을 보냈어요. 콩이 비밀방에서 쉬었어요.", text);

        String sent = writer.received.get(0);
        for (String secret : new String[] {"콩", "비밀방", "준호", "example.com", "거실", "2026"}) assertFalse(sent.contains(secret), secret);
        for (String fact : new String[] {"안정까지 걸린 시간: 2분 5초", "{구역1}에 머문 시간: 5분", "영상 길이: 10분", "(잠정)", "이전 외출과의 차이: 같음"}) {
            assertTrue(sent.contains(fact), sent);
        }
        assertEquals(text, call(post(url), null).json.at("/data/text").asText());
        assertEquals(text, call(get(url), null).json.at("/data/text").asText());
        assertEquals(1, writer.received.size());
    }

    @Test
    void R009_unusableTextIsDiscardedAndRetriedOnce() throws Exception {
        String url = analyzed("2026-03-03T10:00:00", true);
        writer.replies.add("{아이}는 7분 만에 편안해졌어요."); // 입력에 없는 숫자
        writer.replies.add("{아이}는 편안했어요.");
        assertEquals("콩은 편안했어요.", call(post(url), null).json.at("/data/text").asText());

        String other = analyzed("2026-03-04T10:00:00", true);
        writer.replies.add("분리불안으로 보여요. 병원에서 진단을 받으세요.");
        writer.replies.add("{이름}은 편안했어요."); // 보내지 않은 기호
        Reply failed = call(post(other), null);
        assertEquals(502, failed.status);
        assertEquals("NARRATIVE_FAILED", failed.json.path("code").asText());
        assertTrue(call(get(other), null).json.at("/data/text").isNull());
        assertEquals(200, call(get(other.replace("/narrative", "/report")), null).status); // 설명이 없어도 리포트는 보인다
    }

    @Test
    void R009_unrecognizedSessionAndOtherHouseholdAreRefused() throws Exception {
        String unknown = analyzed("2026-03-03T10:00:00", false);
        assertFalse(call(get(unknown), null).json.at("/data/available").asBoolean());
        assertEquals(409, call(post(unknown), null).status);
        String mine = analyzed("2026-03-04T10:00:00", true);
        signUp();
        assertEquals(404, call(post(mine), null).status);
        assertTrue(writer.received.isEmpty());
    }

    @Test
    void R009_dailyLimitCountsRetriesPerHousehold() throws Exception {
        String url = analyzed("2026-03-03T10:00:00", true);
        for (int i = 0; i < 10; i++) writer.replies.add("99999");
        for (int i = 0; i < 5; i++) assertEquals(502, call(post(url), null).status);
        Reply limited = call(post(url), null);
        assertEquals(429, limited.status);
        assertEquals("NARRATIVE_LIMIT", limited.json.path("code").asText());
        assertEquals(10, writer.received.size());
        signUp();
        assertEquals(200, call(post(analyzed("2026-03-03T10:00:00", true)), null).status);
    }

    private long report(String from, String to) throws Exception {
        return call(post("/api/v1/pets/" + pet + "/reports"), "{\"fromDate\":\"" + from + "\",\"toDate\":\"" + to + "\"}").json.at("/data/reportId").asLong();
    }

    @Test
    void E001_periodSummaryIsSavedAndShownThroughTheLink() throws Exception {
        for (String day : new String[] {"03", "04", "05", "17"}) analyzed("2026-03-" + day + "T10:00:00", true);
        String url = "/api/v1/reports/" + report("2026-03-01", "2026-03-20");
        assertTrue(call(get(url), null).json.at("/data/summary").isNull());

        writer.replies.add("{아이}는 4주 동안 기록됐습니다."); // 4회는 있지만 4주는 없다
        writer.replies.add("{아이}는 3주 동안 4회 기록됐습니다.");
        String text = call(post(url + "/summary"), null).json.at("/data/summary").asText();
        assertEquals("콩은 3주 동안 4회 기록됐습니다.", text);
        String sent = writer.received.get(0);
        for (String secret : new String[] {"콩", "비밀방", "준호", "example.com", "2026", "03-"}) assertFalse(sent.contains(secret), secret);
        for (String fact : new String[] {"기간: 3주", "기록: 모두 4회\n", "4회 가운데", "1주차: 기록 3회", "3주차: 기록 1회", "첫 주와 마지막 주의 평균 불안지수"}) {
            assertTrue(sent.contains(fact), sent);
        }
        assertEquals(text, call(post(url + "/summary"), null).json.at("/data/summary").asText()); // 다시 만들지 않는다
        assertEquals(2, writer.received.size());

        String link = call(post(url + "/share-links"), "{\"expiresInDays\":7,\"scope\":\"SUMMARY\"}").json.at("/data/url").asText();
        String shared = "/api/v1/share/" + link.substring(link.lastIndexOf('/') + 1), owner = token;
        token = null;
        assertEquals(text, call(get(shared), null).json.at("/data/summary").asText());
        token = owner;
        assertEquals(200, call(delete(url + "/summary"), null).status);
        token = null;
        assertTrue(call(get(shared), null).json.at("/data/summary").isNull());

        signUp();
        assertEquals(404, call(post(url + "/summary"), null).status);
        assertEquals(404, call(delete(url + "/summary"), null).status);
        assertEquals(2, writer.received.size());
    }

    @Test
    void E001_oneWeekReportSaysItCannotCompare() throws Exception {
        analyzed("2026-03-03T10:00:00", true);
        String url = "/api/v1/reports/" + report("2026-03-01", "2026-03-09") + "/summary";
        writer.replies.add("진단이 필요합니다.");
        writer.replies.add("치료가 필요합니다.");
        assertEquals(502, call(post(url), null).status);
        assertTrue(writer.received.get(0).contains("(기록이 적음)") && writer.received.get(0).contains("비교할 수 없음"), writer.received.get(0));
    }
}
