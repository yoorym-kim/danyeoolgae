package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

/** 요약·리포트(R009), 추세(R006), 목록(S006) 응답 JSON 전체를 고정한다. 없는 필드와 null도 구분한다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReportContractTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;

    private String token;
    private long scene;
    private long pet;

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

    private long create(String startedAt) throws Exception {
        return send(post("/api/v1/sessions"), "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\",\"startedAt\":\""
            + startedAt + "\"}").at("/data/sessionId").asLong();
    }

    /** 600초 영상. zones는 {구역, 초} 순서쌍이며 비우면 인식된 행동이 없는 결과다. */
    private long analyzed(String startedAt, Object... zones) throws Exception {
        long sid = create(startedAt);
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = send(post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").at("/data/uploadId").asText();
        send(post(base + "/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}");
        String events = zones.length == 0 ? "" : "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"LYING\",\"startSec\":0,\"endSec\":600}";
        StringBuilder places = new StringBuilder();
        for (int i = 0; i < zones.length; i += 2) {
            places.append(i == 0 ? "" : ",").append("{\"trackId\":1,\"zone\":\"" + zones[i] + "\",\"seconds\":" + zones[i + 1] + "}");
        }
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON)
            .content("{\"idempotencyKey\":\"rc-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":600,\"events\":[" + events
                + "],\"placeStats\":[" + places + "]}"));
        return sid;
    }

    /** 기대값의 s1~s6, PET 자리를 실제 ID로 바꿔 응답 전체를 비교한다. */
    private void assertData(String url, String expected) throws Exception {
        for (int i = ids.length - 1; i >= 0; i--) expected = expected.replace("#" + (i + 1), String.valueOf(ids[i]));
        expected = expected.replace("#PET", String.valueOf(pet));
        assertEquals(om.readTree("{\"code\":\"SUCCESS\",\"message\":\"성공\",\"data\":" + expected + "}"), send(get(url), null), url);
    }

    private long[] ids;

    private void seed(String email) throws Exception {
        signUp(email);
        ids = new long[] {
            analyzed("2026-03-03T10:00:00", "러그", 600),
            analyzed("2026-03-04T10:00:00", "러그", 600),
            analyzed("2026-03-04T12:00:00", "러그", 600),   // 안정 3회 연속 → EXTEND
            analyzed("2026-03-10T10:00:00", "러그", 200, "소파", 400), // 본인 기준선
            analyzed("2026-03-11T10:00:00"),               // UNKNOWN
            create("2026-03-12T10:00:00")};                // 분석 전
    }

    private static final String ZERO_METRICS = "{\"calmAfterSec\":0,\"anxietyOnsetSec\":null,\"doorZoneRatio\":0.0,\"pacingScore\":0.0}";

    private static String bars(String calmDelay, String baseline) {
        return "[{\"name\":\"calmDelay\",\"value\":" + calmDelay + ",\"baseline\":" + baseline + "},"
            + "{\"name\":\"onsetEarliness\",\"value\":0.0,\"baseline\":" + baseline + "},"
            + "{\"name\":\"doorZoneRatio\",\"value\":0.0,\"baseline\":" + baseline + "},"
            + "{\"name\":\"pacingScore\",\"value\":0.0,\"baseline\":" + baseline + "}]";
    }

    private static String report(String head, String bars, String zoneStay, String comparison, String recommendation) {
        return "{" + head + ",\"charts\":{\"metrics\":" + bars + ",\"zoneStay\":" + zoneStay + "},\"comparison\":" + comparison
            + ",\"recommendations\":[" + recommendation + "],\"disclaimer\":\"기록과 참고 자료이며 전문가 상담을 권고합니다\"}";
    }

    private static String extend(int streak) {
        return "{\"type\":\"EXTEND\",\"plannedMinutes\":15,\"text\":\"안정 상태가 " + streak + "회 이어졌습니다. 외출 시간을 조금 늘려볼 수 있어요.\"}";
    }

    @Test
    void R009_summaryAndReportJsonIsFixed() throws Exception {
        seed("rc1@example.com");
        String base = "/api/v1/sessions/";

        assertData(base + ids[0] + "/summary", "{\"sessionId\":#1,\"grade\":\"STABLE\",\"learning\":true,\"metrics\":" + ZERO_METRICS
            + ",\"anxietyIndex\":0,\"suggestion\":{\"type\":\"KEEP\"}}");
        assertData(base + ids[0] + "/report", report("\"sessionId\":#1,\"grade\":\"STABLE\",\"anxietyIndex\":0,\"learning\":true",
            bars("0.0", "null"), "[{\"zone\":\"러그\",\"seconds\":600}]",
            "{\"previousSessionId\":null,\"anxietyIndexDelta\":null,\"changes\":[]}",
            "{\"type\":\"KEEP\",\"text\":\"같은 길이로 한 번 더 해 보세요.\"}"));

        assertData(base + ids[3] + "/summary", "{\"sessionId\":#4,\"grade\":\"STABLE\",\"learning\":false,\"metrics\":" + ZERO_METRICS
            + ",\"anxietyIndex\":20,\"suggestion\":{\"type\":\"EXTEND\"}}");
        assertData(base + ids[3] + "/report", report("\"sessionId\":#4,\"grade\":\"STABLE\",\"anxietyIndex\":20,\"learning\":false",
            bars("0.0", "0.0"), "[{\"zone\":\"러그\",\"seconds\":200},{\"zone\":\"소파\",\"seconds\":400}]",
            "{\"previousSessionId\":#3,\"anxietyIndexDelta\":20,\"changes\":["
                + "{\"zone\":\"러그\",\"note\":\"체류 시간 감소\"},{\"zone\":\"소파\",\"note\":\"체류 시간 증가\"}]}",
            extend(4)));

        assertData(base + ids[4] + "/summary", "{\"sessionId\":#5,\"grade\":\"UNKNOWN\",\"learning\":false,\"metrics\":"
            + "{\"calmAfterSec\":null,\"anxietyOnsetSec\":null,\"doorZoneRatio\":0.0,\"pacingScore\":0.0},"
            + "\"anxietyIndex\":null,\"suggestion\":{\"type\":\"NONE\"}}");
        assertData(base + ids[4] + "/report", report("\"sessionId\":#5,\"grade\":\"UNKNOWN\",\"anxietyIndex\":null,\"learning\":false",
            bars("1.0", "null").replace("\"onsetEarliness\",\"value\":1.0", "\"onsetEarliness\",\"value\":0.0"), "[]",
            "{\"previousSessionId\":#4,\"anxietyIndexDelta\":null,\"changes\":[]}",
            "{\"type\":\"NONE\",\"text\":\"행동이 충분히 인식되지 않아 제안을 드리기 어려워요. 영상의 각도와 밝기를 확인해 주세요.\"}"));
    }

    @Test
    void R006_progressJsonIsFixed() throws Exception {
        seed("rc2@example.com");
        String url = "/api/v1/pets/" + pet + "/progress?from=2026-03-01&to=2026-03-31";
        String tail = ",\"avgAnxietyOnsetSec\":null,\"avgAnxietyIndex\":";
        assertData(url, "{\"points\":[{\"weekStart\":\"2026-03-02\",\"sessions\":3" + tail + "0,\"stableRatio\":1.0},"
            + "{\"weekStart\":\"2026-03-09\",\"sessions\":1" + tail + "20,\"stableRatio\":1.0}]}");
        assertData(url + "&unit=DAY", "{\"points\":[{\"date\":\"2026-03-03\",\"sessions\":1" + tail + "0,\"stableRatio\":1.0},"
            + "{\"date\":\"2026-03-04\",\"sessions\":2" + tail + "0,\"stableRatio\":1.0},"
            + "{\"date\":\"2026-03-10\",\"sessions\":1" + tail + "20,\"stableRatio\":1.0}]}");
    }

    private static String item(int n, String status, String grade, String day) {
        return "{\"sessionId\":#" + n + ",\"petIds\":[#PET],\"status\":\"" + status + "\",\"grade\":" + grade
            + ",\"startedAt\":\"2026-03-" + day + "T10:00:00\"}";
    }

    @Test
    void S006_sessionListJsonIsFixed() throws Exception {
        seed("rc3@example.com");
        assertData("/api/v1/sessions?size=3", "{\"items\":[" + item(6, "PLANNED", "null", "12") + ","
            + item(5, "ANALYZED", "null", "11") + "," + item(4, "ANALYZED", "null", "10") + "],\"page\":0,\"totalElements\":6}");
    }
}
