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
@SpringBootTest(properties = "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.danyeoolgae.ReportContractTest$ThreadQueryCounter")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReportContractTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;

    /** 요청 스레드의 SQL만 센다. 전역 통계는 OutboxPublisher의 주기 조회가 섞여 값이 흔들린다. */
    public static class ThreadQueryCounter implements org.hibernate.resource.jdbc.spi.StatementInspector {
        private static final ThreadLocal<int[]> COUNT = ThreadLocal.withInitial(() -> new int[1]);

        @Override
        public String inspect(String sql) {
            COUNT.get()[0]++;
            return sql;
        }
    }

    private int queries(String url) throws Exception {
        ThreadQueryCounter.COUNT.remove();
        send(get(url), null); // MockMvc는 테스트 스레드에서 처리한다
        return ThreadQueryCounter.COUNT.get()[0];
    }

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
            create("2026-03-12T10:00:00")};                // 분석 전. 올리는 중
        send(post("/api/v1/sessions/" + ids[5] + "/upload"), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}");
    }

    private static final String ZERO_METRICS = "{\"calmAfterSec\":0,\"anxietyOnsetSec\":null,\"doorZoneRatio\":0.0,\"pacingScore\":0.0}";

    private static String bars(String calmDelay, String baseline) {
        return "[{\"name\":\"calmDelay\",\"value\":" + calmDelay + ",\"baseline\":" + baseline + "},"
            + "{\"name\":\"onsetEarliness\",\"value\":0.0,\"baseline\":" + baseline + "},"
            + "{\"name\":\"doorZoneRatio\",\"value\":0.0,\"baseline\":" + baseline + "},"
            + "{\"name\":\"pacingScore\",\"value\":0.0,\"baseline\":" + baseline + "}]";
    }

    private static String report(String head, String bars, String zoneStay, String otherSec, String comparison, String recommendation) {
        return "{" + head + ",\"charts\":{\"metrics\":" + bars + ",\"zoneStay\":" + zoneStay + ",\"otherSec\":" + otherSec
            + ",\"durationSec\":600,\"visibleSec\":" + ("null".equals(otherSec) ? 0 : 600) + "},\"comparison\":" + comparison
            + ",\"recommendations\":[" + recommendation + "],\"disclaimer\":\"기록과 참고 자료이며 전문가 상담을 권고합니다\"}";
    }

    private static String extend(int streak) {
        return "{\"type\":\"EXTEND\",\"plannedMinutes\":15,\"text\":\"안정 상태가 " + streak + "회 이어졌어요. 외출 시간을 조금 늘려 볼 수 있어요.\",\"steps\":[\"다음 외출은 15분쯤으로 잡아 보세요.\",\"이번에 편안했던 환경을 그대로 유지해 주세요. 물과 좋아하는 장난감도 챙겨 주세요.\",\"늘린 뒤에 불안 신호가 커지면 이번 길이(10분)로 돌아가면 돼요.\",\"카메라를 같은 자리에 두고 찍으면 이번 기록과 비교하기 쉬워요.\"]}";
    }

    @Test
    void R009_summaryAndReportJsonIsFixed() throws Exception {
        seed("rc1@example.com");
        String base = "/api/v1/sessions/";

        assertData(base + ids[0] + "/summary", "{\"sessionId\":#1,\"petId\":#PET,\"grade\":\"STABLE\",\"learning\":true,\"metrics\":" + ZERO_METRICS
            + ",\"anxietyIndex\":0,\"suggestion\":{\"type\":\"KEEP\"}}");
        assertData(base + ids[0] + "/report", report("\"sessionId\":#1,\"petId\":#PET,\"grade\":\"STABLE\",\"anxietyIndex\":0,\"learning\":true",
            bars("0.0", "null"), "[{\"zone\":\"러그\",\"seconds\":600}]", "0",
            "{\"previousSessionId\":null,\"anxietyIndexDelta\":null,\"changes\":[],\"previous\":null}",
            "{\"type\":\"KEEP\",\"plannedMinutes\":10,\"text\":\"같은 길이로 한 번 더 해 보세요.\",\"steps\":[\"다음 외출도 10분쯤으로 해 보세요.\",\"이번에 편안했던 환경을 그대로 유지해 주세요. 물과 좋아하는 장난감도 챙겨 주세요.\",\"기록이 3회 쌓이면 이 아이의 평소와 비교해 드려요. 지금은 1회예요.\",\"카메라를 같은 자리에 두고 찍으면 이번 기록과 비교하기 쉬워요.\"]}"));

        assertData(base + ids[3] + "/summary", "{\"sessionId\":#4,\"petId\":#PET,\"grade\":\"STABLE\",\"learning\":false,\"metrics\":" + ZERO_METRICS
            + ",\"anxietyIndex\":20,\"suggestion\":{\"type\":\"EXTEND\"}}");
        assertData(base + ids[3] + "/report", report("\"sessionId\":#4,\"petId\":#PET,\"grade\":\"STABLE\",\"anxietyIndex\":20,\"learning\":false",
            bars("0.0", "0.0"), "[{\"zone\":\"러그\",\"seconds\":200},{\"zone\":\"소파\",\"seconds\":400}]", "0",
            "{\"previousSessionId\":#3,\"anxietyIndexDelta\":20,\"changes\":["
                + "{\"zone\":\"러그\",\"note\":\"체류 시간 감소\"},{\"zone\":\"소파\",\"note\":\"체류 시간 증가\"}],\"previous\":{\"sessionId\":#3,\"startedAt\":\"2026-03-04T12:00:00\",\"grade\":\"STABLE\",\"anxietyIndex\":0,\"durationSec\":600,\"calmAfterSec\":0,\"anxietyOnsetSec\":null}}",
            extend(4)));

        assertData(base + ids[4] + "/summary", "{\"sessionId\":#5,\"petId\":#PET,\"grade\":\"UNKNOWN\",\"learning\":false,\"metrics\":"
            + "{\"calmAfterSec\":null,\"anxietyOnsetSec\":null,\"doorZoneRatio\":0.0,\"pacingScore\":0.0},"
            + "\"anxietyIndex\":null,\"suggestion\":{\"type\":\"NONE\"}}");
        assertData(base + ids[4] + "/report", report("\"sessionId\":#5,\"petId\":#PET,\"grade\":\"UNKNOWN\",\"anxietyIndex\":null,\"learning\":false",
            bars("1.0", "null").replace("\"onsetEarliness\",\"value\":1.0", "\"onsetEarliness\",\"value\":0.0"), "[]", "null",
            "{\"previousSessionId\":#4,\"anxietyIndexDelta\":null,\"changes\":[],\"previous\":{\"sessionId\":#4,\"startedAt\":\"2026-03-10T10:00:00\",\"grade\":\"STABLE\",\"anxietyIndex\":20,\"durationSec\":600,\"calmAfterSec\":0,\"anxietyOnsetSec\":null}}",
            "{\"type\":\"NONE\",\"text\":\"행동이 충분히 인식되지 않아 제안을 드리기 어려워요. 영상의 각도와 밝기를 확인해 주세요.\",\"steps\":[\"아이가 자주 머무는 곳이 화면 가운데에 오게 카메라를 옮겨 주세요.\",\"커튼이나 조명으로 화면이 너무 어둡거나 역광이 되지 않게 해 주세요.\",\"나가기 전에 짧게 찍어 아이가 잘 보이는지 확인해 주세요.\"]}"));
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

    @Test
    void Z004_placesAreRankedWithRatioPerPeriod() throws Exception {
        seed("rc-places@example.com");
        String url = "/api/v1/pets/" + pet + "/places?from=2026-03-01&to=2026-03-31";
        assertData(url, "{\"places\":[{\"zone\":\"러그\",\"seconds\":2000,\"ratio\":0.83,\"points\":["
            + "{\"date\":\"2026-03-02\",\"seconds\":1800,\"ratio\":1.0},{\"date\":\"2026-03-09\",\"seconds\":200,\"ratio\":0.33}]},"
            + "{\"zone\":\"소파\",\"seconds\":400,\"ratio\":0.17,\"points\":["
            + "{\"date\":\"2026-03-02\",\"seconds\":0,\"ratio\":0.0},{\"date\":\"2026-03-09\",\"seconds\":400,\"ratio\":0.67}]}]}");
        assertData("/api/v1/pets/" + pet + "/places?from=2026-04-01&to=2026-04-30", "{\"places\":[]}");
        assertEquals("INVALID_RANGE", send(get(url + "&unit=MONTH"), null).path("code").asText());
        long mine = pet;
        signUp("rc-places-other@example.com");
        assertEquals("PET_NOT_FOUND", send(get("/api/v1/pets/" + mine + "/places?from=2026-03-01&to=2026-03-31"), null).path("code").asText());
    }

    @Test
    void R006_sharedReportTrendJsonIsFixed() throws Exception {
        seed("rc4@example.com");
        long report = send(post("/api/v1/pets/" + pet + "/reports"), "{\"fromDate\":\"2026-03-01\",\"toDate\":\"2026-03-09\"}")
            .at("/data/reportId").asLong();
        assertData("/api/v1/reports/" + report, "{\"reportId\":" + report + ",\"petId\":#PET,\"sessionCount\":3,\"disclaimer\":\"기록과 참고 자료이며 전문가 상담을 권고합니다\",\"fromDate\":\"2026-03-01\",\"toDate\":\"2026-03-09\","
            + "\"trend\":[{\"weekStart\":\"2026-03-02\",\"sessions\":3,\"avgAnxietyOnsetSec\":null,\"avgAnxietyIndex\":0,\"stableRatio\":1.0}],"
            + "\"clips\":[],\"summary\":null,\"summaryAvailable\":true}");
    }

    /** 세션 수가 늘어도 목록 조회의 쿼리 수는 같아야 한다(N+1 방지). */
    @Test
    void S006_sessionListQueryCountDoesNotGrowWithSessions() throws Exception {
        signUp("rc5@example.com");
        analyzed("2026-03-03T10:00:00", "러그", 600);
        analyzed("2026-03-04T10:00:00", "러그", 600);
        int one = queries("/api/v1/sessions?size=1");
        int two = queries("/api/v1/sessions?size=2");
        org.junit.jupiter.api.Assertions.assertTrue(one > 0, "쿼리가 수집되지 않음");
        assertEquals(one, two);
    }

    private static String item(int n, String status, String grade, String day) {
        return "{\"sessionId\":#" + n + ",\"petIds\":[#PET],\"status\":\"" + status + "\",\"grade\":" + grade
            + ",\"startedAt\":\"2026-03-" + day + "T10:00:00\",\"needsAssignment\":false,\"petGrades\":"
            + (grade.equals("null") ? "[]" : "[{\"petId\":#PET,\"grade\":" + grade + "}]") + ",\"durationSec\":" + (grade.equals("null") ? "null" : "600") + "}";
    }

    @Test
    void S006_sessionListFillsGradeAndNullBeforeAnalysis() throws Exception {
        seed("rc3@example.com");
        assertData("/api/v1/sessions?size=3", "{\"items\":[" + item(6, "PLANNED", "null", "12") + ","
            + item(5, "ANALYZED", "\"UNKNOWN\"", "11") + "," + item(4, "ANALYZED", "\"STABLE\"", "10") + "],\"page\":0,\"totalElements\":6}");
    }

    @Test
    void R009_R006_S006_openApiExposesFieldsNullableAndEnums() throws Exception {
        JsonNode docs = send(get("/api/v1/docs"), null);
        assertFields(docs, "SessionSummary", "sessionId,petId,grade,learning,metrics,anxietyIndex,suggestion");
        assertFields(docs, "SummaryMetrics", "calmAfterSec,anxietyOnsetSec,doorZoneRatio,pacingScore");
        assertFields(docs, "SuggestionType", "type");
        assertFields(docs, "SessionReport", "sessionId,petId,grade,anxietyIndex,learning,charts,comparison,recommendations,disclaimer");
        assertFields(docs, "ReportCharts", "metrics,zoneStay,otherSec,durationSec,visibleSec");
        assertFields(docs, "MetricBar", "name,value,baseline");
        assertFields(docs, "ZoneStay", "zone,seconds");
        assertFields(docs, "Comparison", "previousSessionId,anxietyIndexDelta,changes,previous");
        assertFields(docs, "PreviousSession", "sessionId,startedAt,grade,anxietyIndex,durationSec,calmAfterSec,anxietyOnsetSec");
        assertFields(docs, "ZoneChange", "zone,note");
        assertFields(docs, "Recommendation", "type,plannedMinutes,text,steps");
        assertFields(docs, "Progress", "points");
        assertFields(docs, "ProgressPoint", "weekStart,date,sessions,avgAnxietyOnsetSec,avgAnxietyIndex,stableRatio");
        assertFields(docs, "PageDto", "items,page,totalElements");
        assertFields(docs, "Item", "sessionId,petIds,status,grade,startedAt,needsAssignment,petGrades,durationSec");

        JsonNode schemas = docs.at("/components/schemas");
        assertEquals(om.readTree("[\"STABLE\",\"MILD\",\"ANXIOUS\",\"UNKNOWN\"]"), schemas.at("/Item/properties/grade/enum"));
        assertEquals(om.readTree("[\"KEEP\",\"EXTEND\",\"STEP_BACK\",\"NONE\"]"), schemas.at("/Recommendation/properties/type/enum"));
        for (String nullable : new String[] {"/Item/properties/grade", "/SessionSummary/properties/anxietyIndex",
            "/SummaryMetrics/properties/calmAfterSec", "/MetricBar/properties/baseline", "/Comparison/properties/previousSessionId",
            "/ProgressPoint/properties/avgAnxietyOnsetSec"}) {
            assertEquals(true, schemas.at(nullable + "/nullable").asBoolean(), nullable);
        }
        // 조건부 필드는 required에 넣지 않는다
        for (String optional : new String[] {"/Recommendation/plannedMinutes", "/ProgressPoint/weekStart", "/ProgressPoint/date"}) {
            String[] p = optional.substring(1).split("/");
            for (JsonNode name : schemas.path(p[0]).path("required")) org.junit.jupiter.api.Assertions.assertNotEquals(p[1], name.asText());
        }
    }

    private void assertFields(JsonNode docs, String schema, String fields) {
        java.util.Set<String> actual = new java.util.HashSet<>();
        docs.at("/components/schemas/" + schema + "/properties").fieldNames().forEachRemaining(actual::add);
        assertEquals(java.util.Set.of(fields.split(",")), actual, schema);
    }
}
