package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.infra.storage.FakeVideoStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** P004 개체 지정(관련 V002 R005 S006). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TrackAssignmentTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.danyeoolgae.service.MetricsService metrics;

    private record Reply(int status, JsonNode body) {
        JsonNode data() { return body.path("data"); }
        String code() { return body.path("code").asText(); }
    }

    private record Home(String token, long scene, long a, long b) {}

    private Reply send(String token, MockHttpServletRequestBuilder req, String json) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        var res = mvc.perform(req).andReturn().getResponse();
        return new Reply(res.getStatus(), om.readTree(res.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private Home home(String email) throws Exception {
        String login = "{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"";
        send(null, post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        String t = send(null, post("/api/v1/auth/login"), login + "}").data().path("accessToken").asText();
        long scene = send(t, post("/api/v1/scenes"), "{\"name\":\"거실\"}").data().path("sceneId").asLong();
        long a = send(t, post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").data().path("petId").asLong();
        long b = send(t, post("/api/v1/pets"), "{\"name\":\"콩이\",\"species\":\"DOG\"}").data().path("petId").asLong();
        return new Home(t, scene, a, b);
    }

    private long upload(Home h, String petIds) throws Exception { return upload(h, petIds, 4); }

    private long upload(Home h, String petIds, int day) throws Exception {
        long sid = send(h.token, post("/api/v1/sessions"), "{\"sceneId\":" + h.scene + ",\"petIds\":[" + petIds
            + "],\"mode\":\"UPLOAD\",\"startedAt\":\"2026-03-0" + day + "T10:00:00\"}").data().path("sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = send(h.token, post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").data().path("uploadId").asText();
        send(h.token, post(base + "/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}");
        return sid;
    }

    private void result(long sid, String tracks, String events, String places) throws Exception {
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        assertEquals(200, mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"idempotencyKey\":\"ta-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":1800,"
                + "\"tracks\":[" + tracks + "],\"events\":[" + events + "],\"placeStats\":[" + places + "]}")).andReturn().getResponse().getStatus());
    }

    private static String state(int track, String label, int start, int end, String zone) {
        return "{\"trackId\":" + track + ",\"type\":\"STATE\",\"label\":\"" + label + "\",\"startSec\":" + start + ",\"endSec\":" + end
            + ",\"zone\":\"" + zone + "\"}";
    }

    private static String place(int track, String zone, int sec) {
        return "{\"trackId\":" + track + ",\"zone\":\"" + zone + "\",\"seconds\":" + sec + "}";
    }

    /** 트랙 1·3은 같은 아이(추적 ID가 바뀜), 트랙 2는 다른 아이. */
    private long twoDogSession(Home h) throws Exception { return twoDogSession(h, 4); }

    private long twoDogSession(Home h, int day) throws Exception {
        long sid = upload(h, h.a + "," + h.b, day);
        String key = "sessions/" + sid + "/";
        result(sid,
            "{\"trackId\":1,\"distance\":5,\"turns\":5,\"thumbnailKey\":\"" + key + "t1.jpg\"},"
                + "{\"trackId\":2,\"distance\":30,\"turns\":40,\"thumbnailKey\":\"sessions/999999/other.jpg\"},"
                + "{\"trackId\":3,\"distance\":10,\"turns\":10,\"thumbnailKey\":\"" + key + "../999999/x.jpg\"}",
            state(1, "LYING", 0, 900, "러그") + "," + state(3, "PACING", 900, 1000, "현관") + ","
                + state(2, "PACING", 0, 600, "현관") + "," + state(2, "LYING", 600, 1800, "소파"),
            place(1, "러그", 900) + "," + place(3, "현관", 100) + "," + place(2, "현관", 600) + "," + place(2, "소파", 1200));
        return sid;
    }

    private Reply assign(String token, long sid, Object... pairs) throws Exception {
        StringBuilder sb = new StringBuilder("{\"assignments\":[");
        for (int i = 0; i < pairs.length; i += 2) {
            sb.append(i == 0 ? "" : ",").append("{\"trackId\":" + pairs[i] + ",\"petId\":" + pairs[i + 1] + "}");
        }
        return send(token, put("/api/v1/sessions/" + sid + "/tracks/pets"), sb.append("]}").toString());
    }

    private Reply report(Home h, long sid, String query) throws Exception {
        return send(h.token, get("/api/v1/sessions/" + sid + "/report" + query), null);
    }

    private int metricRows(long sid) {
        return jdbc.queryForObject("select count(*) from session_metrics where session_id = ?", Integer.class, sid);
    }

    private JsonNode listItem(Home h, long sid) throws Exception {
        for (JsonNode item : send(h.token, get("/api/v1/sessions?size=100"), null).data().path("items")) {
            if (item.path("sessionId").asLong() == sid) return item;
        }
        throw new AssertionError("목록에 없음 " + sid);
    }

    @Test
    void P004_multiPetSessionWaitsForAssignment() throws Exception {
        Home h = home("ta1@example.com");
        long sid = upload(h, h.a + "," + h.b);
        Reply early = send(h.token, get("/api/v1/sessions/" + sid + "/tracks"), null);
        assertEquals(409, early.status);
        assertEquals("INVALID_SESSION_STATE", early.code());
        assertEquals("INVALID_SESSION_STATE", assign(h.token, sid, 1, h.a).code());

        sid = twoDogSession(h);
        assertEquals(0, metricRows(sid));
        for (String view : new String[] {"/report", "/summary", "/report?petId=" + h.a}) {
            Reply r = send(h.token, get("/api/v1/sessions/" + sid + view), null);
            assertEquals(409, r.status, view);
            assertEquals("PETS_NOT_ASSIGNED", r.code(), view);
        }
        JsonNode item = listItem(h, sid);
        assertTrue(item.path("needsAssignment").asBoolean());
        assertTrue(item.path("grade").isNull());
        assertEquals(0, item.path("petGrades").size());
        assertTrue(send(h.token, get("/api/v1/sessions/" + sid), null).data().path("needsAssignment").asBoolean());

        // 지정 전 세션은 진척과 기간 리포트에 세지 않는다
        String progress = "/api/v1/pets/" + h.a + "/progress?from=2026-03-01&to=2026-03-09";
        assertEquals(0, send(h.token, get(progress), null).data().path("points").size());
        assertEquals("NO_ANALYZED_SESSION", send(h.token, post("/api/v1/pets/" + h.a + "/reports"),
            "{\"fromDate\":\"2026-03-01\",\"toDate\":\"2026-03-09\"}").code());

        JsonNode tracks = send(h.token, get("/api/v1/sessions/" + sid + "/tracks"), null).data();
        assertEquals(om.readTree("[{\"trackId\":1,\"petId\":null,\"visibleSec\":900,\"firstSeenSec\":0,\"thumbnailUrl\":\"fake://sessions/"
            + sid + "/t1.jpg\"},{\"trackId\":2,\"petId\":null,\"visibleSec\":1800,\"firstSeenSec\":0,\"thumbnailUrl\":null},"
            + "{\"trackId\":3,\"petId\":null,\"visibleSec\":100,\"firstSeenSec\":900,\"thumbnailUrl\":null}]"), tracks);
    }

    @Test
    void P004_tracksAreNotMixedAndSamePetTracksAreSummed() throws Exception {
        Home h = home("ta2@example.com");
        long sid = twoDogSession(h);
        Reply put = assign(h.token, sid, 1, h.a, 3, h.a, 2, h.b);
        assertEquals(200, put.status);
        assertEquals(h.a, put.data().at("/0/petId").asLong());
        assertEquals(2, metricRows(sid));

        JsonNode a = send(h.token, get("/api/v1/sessions/" + sid + "/summary"), null).data(); // petId 생략 → 가장 작은 아이
        assertEquals(h.a, a.path("petId").asLong());
        assertEquals(0, a.at("/metrics/calmAfterSec").asInt());
        assertEquals(900, a.at("/metrics/anxietyOnsetSec").asInt());
        assertEquals(100.0 / 1800, a.at("/metrics/doorZoneRatio").asDouble(), 1e-9);
        assertEquals(0.375, a.at("/metrics/pacingScore").asDouble(), 1e-9); // 트랙 1·3 이동량 합산
        assertEquals(om.readTree("[{\"zone\":\"러그\",\"seconds\":900},{\"zone\":\"현관\",\"seconds\":100}]"),
            report(h, sid, "").data().at("/charts/zoneStay"));

        JsonNode b = report(h, sid, "?petId=" + h.b).data();
        assertEquals(h.b, b.path("petId").asLong());
        assertEquals(om.readTree("[{\"zone\":\"현관\",\"seconds\":600},{\"zone\":\"소파\",\"seconds\":1200}]"), b.at("/charts/zoneStay"));

        JsonNode item = listItem(h, sid);
        assertEquals(false, item.path("needsAssignment").asBoolean());
        assertTrue(item.path("grade").isNull());
        assertEquals(h.a, item.at("/petGrades/0/petId").asLong());
        assertEquals(h.b, item.at("/petGrades/1/petId").asLong());
        assertEquals(1, send(h.token, get("/api/v1/pets/" + h.a + "/progress?from=2026-03-01&to=2026-03-09"), null)
            .data().at("/points/0/sessions").asInt());
    }

    @Test
    void P004_reassignRecomputesAndIgnoredPetHasNoRow() throws Exception {
        Home h = home("ta3@example.com");
        long sid = twoDogSession(h);
        assign(h.token, sid, 1, h.a, 3, h.a, 2, h.b);
        String before = jdbc.queryForObject("select string_agg(cast(id as varchar), ',' order by id) from session_metrics where session_id = ?",
            String.class, sid);
        // 같은 지정은 다시 계산하지 않는다(순서가 달라도)
        assertEquals(200, assign(h.token, sid, 2, h.b, 3, h.a, 1, h.a).status);
        assertEquals(before, jdbc.queryForObject(
            "select string_agg(cast(id as varchar), ',' order by id) from session_metrics where session_id = ?", String.class, sid));

        assertEquals(200, assign(h.token, sid, 2, h.a, 1, null).status); // 트랙 2는 a, 나머지는 무시
        assertEquals(1, metricRows(sid));
        assertEquals(om.readTree("[{\"zone\":\"현관\",\"seconds\":600},{\"zone\":\"소파\",\"seconds\":1200}]"),
            report(h, sid, "").data().at("/charts/zoneStay"));
        Reply b = report(h, sid, "?petId=" + h.b);
        assertEquals(409, b.status);
        assertEquals("PETS_NOT_ASSIGNED", b.code());

        assertEquals(200, assign(h.token, sid).status); // 전부 해제
        assertEquals(0, metricRows(sid));
        assertTrue(listItem(h, sid).path("needsAssignment").asBoolean());
    }

    @Test
    void P004_validationAndAccess() throws Exception {
        Home h = home("ta4@example.com");
        Home other = home("ta5@example.com");
        long sid = twoDogSession(h);
        assertEquals(404, assign(other.token, sid, 1, other.a).status);
        assertEquals(404, send(other.token, get("/api/v1/sessions/" + sid + "/tracks"), null).status);

        Reply unknown = assign(h.token, sid, 9, h.a);
        assertEquals(404, unknown.status);
        assertEquals("TRACK_NOT_FOUND", unknown.code());
        Reply foreignPet = assign(h.token, sid, 1, other.a);
        assertEquals(400, foreignPet.status);
        assertEquals("INVALID_INPUT", foreignPet.code());
        assertEquals(400, assign(h.token, sid, 1, h.a, 1, h.b).status);
        assertEquals(400, send(h.token, put("/api/v1/sessions/" + sid + "/tracks/pets"), "{}").status);
        assertEquals(400, report(h, sid, "?petId=" + other.a).status);
        assertEquals(0, metricRows(sid));

        long single = upload(h, String.valueOf(h.a));
        result(single, "{\"trackId\":1,\"distance\":1,\"turns\":1}", state(1, "LYING", 0, 1800, "러그"), place(1, "러그", 1800));
        assertEquals(1, metricRows(single)); // 한 마리는 지정 없이 바로 계산
        assertEquals("INVALID_INPUT", assign(h.token, single, 1, h.a).code());
        assertEquals(h.a, report(h, single, "").data().path("petId").asLong());
        JsonNode item = listItem(h, single);
        assertEquals(false, item.path("needsAssignment").asBoolean());
        assertEquals("STABLE", item.path("grade").asText());
        assertEquals(om.readTree("[{\"petId\":" + h.a + ",\"grade\":\"STABLE\"}]"), item.path("petGrades"));

    }

    /** 트랙이 하나도 없으면 지정할 것이 없으므로 아이마다 점수 없는 UNKNOWN으로 끝낸다. */
    @Test
    void P004_multiPetSessionWithoutTracksIsUnknownForEveryPet() throws Exception {
        Home h = home("ta9@example.com");
        long sid = upload(h, h.a + "," + h.b);
        result(sid, "", "", "");
        assertEquals(2, metricRows(sid));
        for (long pet : new long[] {h.a, h.b}) {
            for (String view : new String[] {"/summary", "/report"}) {
                Reply r = send(h.token, get("/api/v1/sessions/" + sid + view + "?petId=" + pet), null);
                assertEquals(200, r.status, view);
                assertEquals("UNKNOWN", r.data().path("grade").asText(), view);
                assertTrue(r.data().path("anxietyIndex").isNull(), view);
            }
        }
        JsonNode item = listItem(h, sid);
        assertEquals(false, item.path("needsAssignment").asBoolean());
        assertTrue(item.path("grade").isNull());
        assertEquals(om.readTree("[{\"petId\":" + h.a + ",\"grade\":\"UNKNOWN\"},{\"petId\":" + h.b + ",\"grade\":\"UNKNOWN\"}]"),
            item.path("petGrades"));
        // 빈 지정을 보내도 UNKNOWN 행은 남는다
        assertEquals(200, assign(h.token, sid).status);
        assertEquals(2, metricRows(sid));
        assertEquals(0, send(h.token, get("/api/v1/pets/" + h.a + "/progress?from=2026-03-01&to=2026-03-09"), null)
            .data().path("points").size());
    }

    @Test
    void P004_deviationAlertIsSentOncePerSessionAndPet() throws Exception {
        Home h = home("ta6@example.com");
        for (int i = 0; i < 3; i++) { // b의 기준선
            long sid = upload(h, String.valueOf(h.b));
            result(sid, "{\"trackId\":1,\"distance\":1,\"turns\":1}", state(1, "LYING", 0, 1800, "러그"), place(1, "러그", 1800));
        }
        long sid = twoDogSession(h);
        String alerts = "/api/v1/pets/" + h.b + "/alerts";
        assertEquals(0, send(h.token, get(alerts), null).data().path("totalElements").asInt());
        assign(h.token, sid, 2, h.b);
        assertEquals(1, send(h.token, get(alerts), null).data().path("totalElements").asInt());
        // 쿨다운(6시간)이 지난 뒤에 다시 지정해도 같은 세션·아이에게는 또 알리지 않는다
        jdbc.update("update notifications set created_at = ? where pet_id = ? and type = 'BASELINE_DEVIATION'",
            java.sql.Timestamp.valueOf("2026-01-01 00:00:00"), h.b);
        assign(h.token, sid);
        assign(h.token, sid, 2, h.b);
        assertEquals(1, send(h.token, get(alerts), null).data().path("totalElements").asInt());
    }

    /** 예전 코드가 첫째 아이 기준으로 저장해 둔 다견 세션의 행은 그대로 보이고, 지정하면 새로 계산한다. */
    @Test
    void P004_legacyFirstPetRowIsKeptUntilAssigned() throws Exception {
        Home h = home("ta7@example.com");
        long sid = twoDogSession(h);
        jdbc.update("insert into session_metrics(session_id, pet_id, duration_sec, door_zone_ratio, pacing_score, anxiety_index, grade,"
            + " learning, zone_stay_json, created_at) values (?, ?, 1800, 0, 0, 10, 'STABLE', true, '{}', current_timestamp)", sid, h.a);
        JsonNode item = listItem(h, sid);
        assertEquals(false, item.path("needsAssignment").asBoolean());
        assertTrue(item.path("grade").isNull());
        assertEquals(om.readTree("[{\"petId\":" + h.a + ",\"grade\":\"STABLE\"}]"), item.path("petGrades"));
        assertEquals(200, report(h, sid, "").status);
        assign(h.token, sid, 2, h.b);
        assertEquals(1, metricRows(sid));
        assertEquals(h.b, report(h, sid, "").data().path("petId").asLong());
    }

    /** 첫째 아이 기준의 예전 행은 '전부 무시'로도 지워져야 한다. */
    @Test
    void P004_ignoringEveryTrackRemovesLegacyRow() throws Exception {
        Home h = home("ta8@example.com");
        long sid = twoDogSession(h);
        jdbc.update("insert into session_metrics(session_id, pet_id, duration_sec, door_zone_ratio, pacing_score, anxiety_index, grade,"
            + " learning, zone_stay_json, created_at) values (?, ?, 1800, 0, 0, 10, 'STABLE', true, '{}', current_timestamp)", sid, h.a);
        assertEquals(200, assign(h.token, sid, 1, null, 2, null).status);
        assertEquals(0, metricRows(sid));
        assertTrue(listItem(h, sid).path("needsAssignment").asBoolean());
    }

    /** 길이를 저장하기 전에 분석한 세션은 마이그레이션이 지표 행의 길이를 옮겨, 행을 지운 뒤에도 같은 길이로 계산한다. */
    @Test
    void P004_migrationBackfillsDurationFromExistingMetrics() {
        String url = "jdbc:h2:mem:p004_upgrade;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        var old = Flyway.configure().dataSource(url, "sa", "").target("6").load();
        old.migrate();
        JdbcTemplate db = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        db.execute("insert into households(name, created_at) values ('h', current_timestamp)");
        db.execute("insert into pets(household_id, name, species, created_at) values (1, 'p', 'DOG', current_timestamp)");
        db.execute("insert into scenes(household_id, name, created_at) values (1, 's', current_timestamp)");
        db.execute("insert into sessions(household_id, scene_id, mode, status, started_at, created_at)"
            + " values (1, 1, 'UPLOAD', 'ANALYZED', current_timestamp, current_timestamp)");
        db.execute("insert into analysis_results(session_id, idempotency_key, model_version, payload, created_at)"
            + " values (1, 'k', 'v1', '{}', current_timestamp)");
        db.execute("insert into session_metrics(session_id, pet_id, duration_sec, grade, learning, zone_stay_json, created_at)"
            + " values (1, 1, 1800, 'STABLE', true, '{}', current_timestamp)");

        Flyway.configure().dataSource(url, "sa", "").load().migrate();

        assertEquals(1800, db.queryForObject("select duration_sec from analysis_results", Integer.class));
    }

    /** S006: 지난 외출을 나중에 올려도 목록은 외출 시작 시각 최신순이다. 같은 시각이면 나중에 만든 것이 먼저. */
    @Test
    void S006_sessionListIsOrderedByStartedAtThenId() throws Exception {
        Home h = home("ta10@example.com");
        long newer = create(h, "2026-03-05T10:00:00");
        long older = create(h, "2026-03-01T10:00:00");
        long sameAsNewer = create(h, "2026-03-05T10:00:00");
        java.util.List<Long> ids = new java.util.ArrayList<>();
        send(h.token, get("/api/v1/sessions"), null).data().path("items").forEach(i -> ids.add(i.path("sessionId").asLong()));
        assertEquals(java.util.List.of(sameAsNewer, newer, older), ids);
        assertEquals(older, send(h.token, get("/api/v1/sessions?size=1&page=2"), null).data().at("/items/0/sessionId").asLong());
    }

    private long create(Home h, String startedAt) throws Exception {
        long sid = send(h.token, post("/api/v1/sessions"), "{\"sceneId\":" + h.scene + ",\"petIds\":[" + h.a
            + "],\"mode\":\"UPLOAD\",\"startedAt\":\"" + startedAt + "\"}").data().path("sessionId").asLong();
        send(h.token, post("/api/v1/sessions/" + sid + "/upload"), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}");
        return sid;
    }

    /** S006: 상세의 petIds·petGrades는 목록 항목과 같다. 지정 전이면 petGrades는 빈 배열이다. */
    @Test
    void P004_S006_sessionDetailHasSamePetsAndGradesAsList() throws Exception {
        Home h = home("ta11@example.com");
        long sid = twoDogSession(h);
        JsonNode before = send(h.token, get("/api/v1/sessions/" + sid), null).data();
        assertEquals(om.readTree("[" + h.a + "," + h.b + "]"), before.path("petIds"));
        assertEquals(om.readTree("[]"), before.path("petGrades"));

        assign(h.token, sid, 2, h.b, 1, h.a);
        JsonNode after = send(h.token, get("/api/v1/sessions/" + sid), null).data();
        JsonNode item = listItem(h, sid);
        assertEquals(item.path("petIds"), after.path("petIds"));
        assertEquals(item.path("petGrades"), after.path("petGrades"));
        assertEquals(h.a, after.at("/petGrades/0/petId").asLong());
        assertEquals(h.b, after.at("/petGrades/1/petId").asLong());

        JsonNode required = send(null, get("/api/v1/docs"), null).body.at("/components/schemas/SessionDetail/required");
        assertTrue(required.toString().contains("\"petIds\"") && required.toString().contains("\"petGrades\""));
    }

    @Test
    void P004_openApiExposesNewFields() throws Exception {
        JsonNode schemas = send(null, get("/api/v1/docs"), null).body.at("/components/schemas");
        assertFields(schemas, "Track", "trackId,petId,visibleSec,firstSeenSec,thumbnailUrl");
        assertFields(schemas, "TrackPet", "trackId,petId");
        assertFields(schemas, "PetGrade", "petId,grade");
        assertTrue(schemas.at("/Item/properties/needsAssignment").isObject());
        assertTrue(schemas.at("/Item/properties/petGrades").isObject());
        assertTrue(schemas.at("/SessionDetail/properties/needsAssignment").isObject());
        assertTrue(schemas.at("/SessionSummary/properties/petId").isObject());
        assertTrue(schemas.at("/SessionReport/properties/petId").isObject());
    }

    private void assertFields(JsonNode schemas, String name, String fields) {
        java.util.Set<String> actual = new java.util.HashSet<>();
        schemas.at("/" + name + "/properties").fieldNames().forEachRemaining(actual::add);
        assertEquals(java.util.Set.of(fields.split(",")), actual, name);
    }

    private boolean learning(Home h, long sid, long pet) throws Exception {
        return report(h, sid, "?petId=" + pet).data().path("learning").asBoolean();
    }

    private void solo(Home h, long sid) throws Exception {
        result(sid, "{\"trackId\":1,\"distance\":5,\"turns\":5}", state(1, "LYING", 0, 1800, "러그"), place(1, "러그", 1800));
    }

    @Test
    void P005_assigningEarlierOutingsLateEndsLearningOfTheFourth() throws Exception {
        Home h = home("ta-learn1@example.com");
        long[] sid = new long[5];
        for (int day = 1; day <= 4; day++) sid[day] = twoDogSession(h, day);
        for (int day = 4; day >= 1; day--) assertEquals(200, assign(h.token, sid[day], 1, h.a, 2, h.b).status); // 최신 기록부터 지정한다
        for (long pet : new long[] {h.a, h.b}) {
            for (int day = 1; day <= 3; day++) assertTrue(learning(h, sid[day], pet), "기록 " + day);
            assertEquals(false, learning(h, sid[4], pet));
        }
        // 앞 기록에서 콩이를 빼면 콩이의 네 번째 기록은 다시 학습 중이다
        assertEquals(200, assign(h.token, sid[2], 1, h.a, 2, null).status);
        assertEquals(false, learning(h, sid[4], h.a));
        assertTrue(learning(h, sid[4], h.b));
    }

    @Test
    void P005_soloAndSharedOutingsCountTogetherInAnyFinishOrder() throws Exception {
        Home h = home("ta-learn2@example.com");
        long first = upload(h, "" + h.a, 1), third = upload(h, "" + h.a, 3), last = upload(h, "" + h.a, 4);
        solo(h, last);
        solo(h, third);
        long second = twoDogSession(h, 2);
        assign(h.token, second, 1, h.a, 2, h.b);
        assertTrue(learning(h, last, h.a));
        solo(h, first);
        assertEquals(false, learning(h, last, h.a));

        // 예전 코드가 남긴 어긋난 표시는 서버가 뜰 때 고친다
        jdbc.update("update session_metrics set learning = true where session_id = ?", last);
        metrics.repair();
        assertEquals(false, learning(h, last, h.a));
    }
}
