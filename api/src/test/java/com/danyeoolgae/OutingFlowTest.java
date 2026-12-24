package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.infra.storage.VideoStorage;
import com.danyeoolgae.service.DataCleanup;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** V001 장면 사진과 이번 외출만의 구역, S002 시작 시각 고치기, S006 기간 조회, E002 외출 리포트 링크. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.storage.type=local", "app.retention.initial-delay-ms=3600000",
    "spring.datasource.url=jdbc:h2:mem:outing;MODE=PostgreSQL"})
class OutingFlowTest {
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 0, 1};
    private static final String LOGIN_VALUE = "Aa1!" + java.util.UUID.randomUUID();
    private static final String ZONE = "[{\"name\":\"%s\",\"polygon\":[[0,0],[1,0],[1,1]]}]";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataCleanup cleanup;
    @SpyBean VideoStorage storage;

    private record Reply(int status, JsonNode body) {
        JsonNode data() { return body.path("data"); }
        String code() { return body.path("code").asText(); }
    }
    private record Home(String token, long pet, long scene) {}

    private Reply send(String token, MockHttpServletRequestBuilder req, String json) throws Exception {
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        if (token != null) req.header("Authorization", "Bearer " + token);
        var res = mvc.perform(req).andReturn().getResponse();
        return new Reply(res.getStatus(), om.readTree(res.getContentAsString(StandardCharsets.UTF_8)));
    }

    private Home home(String email) throws Exception {
        String login = "{\"email\":\"" + email + "\",\"password\":\"" + LOGIN_VALUE + "\"";
        send(null, post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        String t = send(null, post("/api/v1/auth/login"), login + "}").data().path("accessToken").asText();
        long pet = send(t, post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").data().path("petId").asLong();
        return new Home(t, pet, send(t, post("/api/v1/scenes"), "{\"name\":\"거실\"}").data().path("sceneId").asLong());
    }

    private Reply create(Home h, String startedAt, String more) throws Exception {
        return send(h.token, post("/api/v1/sessions"), "{\"sceneId\":" + h.scene + ",\"petIds\":[" + h.pet
            + "],\"mode\":\"UPLOAD\",\"startedAt\":\"" + startedAt + "\"" + more + "}");
    }

    /** 600초 중 앞의 anxiousSec초는 문 앞에서 서성이고 나머지는 누워 있는 외출. */
    private long analyzed(Home h, String day, int anxiousSec) throws Exception {
        long sid = create(h, "2026-03-" + day + "T10:00:00", "").data().path("sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        send(h.token, post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":5}");
        String url = send(h.token, post(base + "/part-urls"), "{\"partNumbers\":[1]}").data().at("/urls/0/url").asText();
        String etag = mvc.perform(put(java.net.URI.create(url)).content("video".getBytes())).andReturn().getResponse().getHeader("ETag");
        send(h.token, post(base + "/complete"), om.writeValueAsString(java.util.Map.of("parts", List.of(java.util.Map.of("partNumber", 1, "etag", etag)))));
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        String events = (anxiousSec == 0 ? "" : "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"PACING\",\"startSec\":0,\"endSec\":" + anxiousSec + ",\"zone\":\"현관\"},")
            + "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"LYING\",\"startSec\":" + anxiousSec + ",\"endSec\":600,\"zone\":\"러그\"}";
        assertEquals(200, mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON)
            .content("{\"idempotencyKey\":\"of-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":600,\"events\":[" + events + "]}")).andReturn().getResponse().getStatus());
        return sid;
    }

    private JsonNode report(Home h, long sid) throws Exception { return send(h.token, get("/api/v1/sessions/" + sid + "/report"), null).data(); }

    private Reply image(String t, long scene, byte[] body) throws Exception {
        return send(t, put("/api/v1/scenes/" + scene + "/image").contentType(MediaType.IMAGE_PNG).content(body), null);
    }

    private int fileStatus(String url) throws Exception { return mvc.perform(get(url)).andReturn().getResponse().getStatus(); }

    @Test
    void V001_sceneImageIsStoredReplacedAndDeletedWithTheHousehold() throws Exception {
        Home h = home("of1@example.com"), other = home("of2@example.com");
        assertTrue(send(h.token, get("/api/v1/scenes"), null).data().get(0).path("imageUrl").isNull());
        String url = image(h.token, h.scene, PNG).data().path("imageUrl").asText();
        assertEquals(200, fileStatus(url));
        assertEquals(url, send(h.token, get("/api/v1/scenes"), null).data().get(0).path("imageUrl").asText());
        String next = image(h.token, h.scene, PNG).data().path("imageUrl").asText();
        assertEquals(404, fileStatus(url));
        assertEquals("UNSUPPORTED_TYPE", image(h.token, h.scene, "<svg onload=1>".getBytes()).code());
        assertEquals(404, image(other.token, h.scene, PNG).status);
        assertEquals(404, send(other.token, delete("/api/v1/scenes/" + h.scene + "/image"), null).status);

        String mine = image(other.token, other.scene, PNG).data().path("imageUrl").asText();
        assertTrue(send(other.token, delete("/api/v1/scenes/" + other.scene + "/image"), null).data().path("imageUrl").isNull());
        assertEquals(404, fileStatus(mine));

        assertEquals(200, send(h.token, delete("/api/v1/users/me"), "{\"password\":\"" + LOGIN_VALUE + "\"}").status);
        assertEquals(404, fileStatus(next));
    }

    @Test
    void V001_zonesCanBeUsedForThisOutingOnly() throws Exception {
        Home h = home("of3@example.com");
        String zones = "/api/v1/scenes/" + h.scene + "/zones";
        send(h.token, put(zones), "{\"zones\":" + ZONE.formatted("현관") + "}");
        long sid = create(h, "2026-03-01T10:00:00", ",\"zones\":" + ZONE.formatted("소파") + ",\"saveZones\":false").data().path("sessionId").asLong();
        assertEquals("현관", send(h.token, get(zones), null).data().get(0).path("name").asText());
        assertTrue(jdbc.queryForObject("select zones_json from sessions where id = ?", String.class, sid).contains("소파"));
        create(h, "2026-03-01T11:00:00", ",\"zones\":" + ZONE.formatted("소파") + ",\"saveZones\":true");
        assertEquals("소파", send(h.token, get(zones), null).data().get(0).path("name").asText());
    }

    @Test
    void S006_listIsFilteredByStartDateBothEndsIncluded() throws Exception {
        Home h = home("of4@example.com");
        for (String at : new String[] {"2026-03-01T23:59:00", "2026-03-02T00:00:00", "2026-03-03T23:59:00", "2026-03-04T00:00:00"}) {
            long sid = create(h, at, "").data().path("sessionId").asLong();
            send(h.token, post("/api/v1/sessions/" + sid + "/upload"), "{\"contentType\":\"video/mp4\",\"sizeBytes\":5}"); // 올리기 전의 기록은 목록에 없다
        }
        assertEquals(2, send(h.token, get("/api/v1/sessions?from=2026-03-02&to=2026-03-03"), null).data().path("totalElements").asInt());
        assertEquals(3, send(h.token, get("/api/v1/sessions?from=2026-03-02"), null).data().path("totalElements").asInt());
        assertEquals(1, send(h.token, get("/api/v1/sessions?to=2026-03-01"), null).data().path("totalElements").asInt());
        assertEquals(400, send(h.token, get("/api/v1/sessions?from=x"), null).status);
    }

    @Test
    void S006_listIsFilteredByOutingLength() throws Exception {
        Home h = home("of9@example.com");
        analyzed(h, "01", 60); // 10분
        long waiting = create(h, "2026-03-02T10:00:00", "").data().path("sessionId").asLong();
        send(h.token, post("/api/v1/sessions/" + waiting + "/upload"), "{\"contentType\":\"video/mp4\",\"sizeBytes\":5}");
        String list = "/api/v1/sessions";
        assertEquals(2, count(h, list));
        assertEquals(1, count(h, list + "?minMinutes=10&maxMinutes=10"));
        assertEquals(1, count(h, list + "?minMinutes=0"), "길이를 모르는 기록은 빠진다");
        assertEquals(0, count(h, list + "?minMinutes=11"));
        assertEquals(0, count(h, list + "?maxMinutes=9"));
        for (String bad : new String[] {"minMinutes=-1", "maxMinutes=1441", "minMinutes=20&maxMinutes=10", "minMinutes=x"}) {
            assertEquals(400, send(h.token, get(list + "?" + bad), null).status, bad);
        }
    }

    @Test
    void S006_listIsSortedByDateOrAnxiety() throws Exception {
        Home h = home("of10@example.com");
        long middle = analyzed(h, "01", 60), calm = analyzed(h, "02", 0), high = analyzed(h, "03", 500);
        long waiting = create(h, "2026-03-04T10:00:00", "").data().path("sessionId").asLong();
        send(h.token, post("/api/v1/sessions/" + waiting + "/upload"), "{\"contentType\":\"video/mp4\",\"sizeBytes\":5}");
        // 점수가 겹쳐도 순서가 정해지게 정해 둔다
        for (long[] s : new long[][] {{middle, 40}, {calm, 10}, {high, 90}}) jdbc.update("update session_metrics set anxiety_index = ? where session_id = ?", s[1], s[0]);

        assertEquals(List.of(waiting, high, calm, middle), order(h, ""));
        assertEquals(List.of(waiting, high, calm, middle), order(h, "?sort=LATEST"));
        assertEquals(List.of(middle, calm, high, waiting), order(h, "?sort=OLDEST"));
        assertEquals(List.of(high, middle, calm, waiting), order(h, "?sort=ANXIETY_HIGH"), "점수가 없는 기록은 맨 뒤");
        assertEquals(List.of(calm, middle, high, waiting), order(h, "?sort=ANXIETY_LOW&petId=" + h.pet));
        assertEquals(List.of(middle), order(h, "?sort=ANXIETY_HIGH&size=1&page=1"));

        // 여러 마리가 나온 외출은 고른 아이의 점수로, 고르지 않았으면 높은 점수로 세운다
        long other = send(h.token, post("/api/v1/pets"), "{\"name\":\"초코\",\"species\":\"DOG\"}").data().path("petId").asLong();
        jdbc.update("insert into session_pets(session_id, pet_id) values (?, ?)", calm, other);
        jdbc.update("insert into session_metrics(session_id, pet_id, duration_sec, visible_sec, anxiety_index, grade, learning, zone_stay_json, created_at)"
            + " values (?, ?, 600, 600, 99, 'ANXIOUS', false, '{}', now())", calm, other);
        assertEquals(List.of(calm, high, middle, waiting), order(h, "?sort=ANXIETY_HIGH"));
        assertEquals(List.of(high, middle, calm, waiting), order(h, "?sort=ANXIETY_HIGH&petId=" + h.pet));
        assertEquals(400, send(h.token, get("/api/v1/sessions?sort=x"), null).status);
    }

    private List<Long> order(Home h, String query) throws Exception {
        List<Long> out = new ArrayList<>();
        send(h.token, get("/api/v1/sessions" + query), null).data().path("items").forEach(i -> out.add(i.path("sessionId").asLong()));
        return out;
    }

    private int count(Home h, String url) throws Exception { return send(h.token, get(url), null).data().path("totalElements").asInt(); }

    private List<String> scores(Home h, long... ids) throws Exception {
        List<String> out = new ArrayList<>();
        for (long id : ids) {
            JsonNode r = report(h, id);
            out.add(r.path("anxietyIndex").asText() + r.path("grade").asText() + r.path("learning").asText() + r.at("/charts/metrics"));
        }
        return out;
    }

    /** 순서를 바꾼 뒤의 점수는 처음부터 그 순서로 분석한 것과 같아야 한다. */
    @Test
    void S002_changingStartRescoresAsIfAnalyzedInThatOrder() throws Exception {
        Home h = home("of5@example.com"), fresh = home("of6@example.com");
        long a = analyzed(h, "01", 60), b = analyzed(h, "02", 0), c = analyzed(h, "03", 300), d = analyzed(h, "04", 120), e = analyzed(h, "05", 200);
        String at = "/api/v1/sessions/" + a;
        jdbc.update("update session_metrics set narrative = '예전 설명'");
        Reply same = send(h.token, patch(at), "{\"startedAt\":\"2026-03-01T12:00:00\"}");
        assertFalse(same.data().path("rescored").asBoolean());
        assertEquals("2026-03-01T12:00:00", same.data().path("startedAt").asText());
        assertEquals(5, jdbc.queryForObject("select count(*) from session_metrics where narrative is not null and pet_id = ?", Integer.class, h.pet));

        assertTrue(send(h.token, patch(at), "{\"startedAt\":\"2026-03-04T18:00:00\"}").data().path("rescored").asBoolean());
        long b2 = analyzed(fresh, "02", 0), c2 = analyzed(fresh, "03", 300), d2 = analyzed(fresh, "04", 120);
        jdbc.update("update sessions set started_at = '2026-03-04 09:00:00' where id = ?", d2); // 같은 날 뒤에 a가 온다
        long a2 = analyzed(fresh, "04", 60), e2 = analyzed(fresh, "05", 200);
        assertEquals(scores(fresh, b2, c2, d2, a2, e2), scores(h, b, c, d, a, e));
        // 점수가 바뀐 기록의 설명만 버린다
        assertTrue(jdbc.queryForObject("select count(*) from session_metrics where narrative is null and pet_id = ?", Integer.class, h.pet) > 0);

        assertEquals(400, send(h.token, patch(at), "{\"startedAt\":\"2999-01-01T00:00:00\"}").status);
        assertEquals(400, send(h.token, patch(at), "{}").status);
        assertEquals(404, send(fresh.token, patch(at), "{\"startedAt\":\"2026-03-01T12:00:00\"}").status);
    }

    @Test
    void E002_oneOutingIsSharedByLinkWithoutVideo() throws Exception {
        Home h = home("of7@example.com"), other = home("of8@example.com");
        long sid = analyzed(h, "01", 60), planned = create(h, "2026-03-02T10:00:00", "").data().path("sessionId").asLong();
        String links = "/api/v1/sessions/" + sid + "/share-links", body = "{\"petId\":" + h.pet + ",\"expiresInDays\":7}";
        Reply made = send(h.token, post(links), body);
        assertEquals(201, made.status);
        String url = made.data().path("url").asText(), open = "/api/v1/share/" + url.substring(url.lastIndexOf('/') + 1);

        JsonNode view = send(null, get(open), null).data(), mine = report(h, sid);
        assertEquals("보리", view.at("/pet/name").asText());
        assertEquals(mine.path("charts"), view.at("/outing/charts"));
        assertEquals(mine.path("anxietyIndex"), view.at("/outing/anxietyIndex"));
        assertEquals(mine.path("recommendations"), view.at("/outing/recommendations"));
        assertEquals(0, view.path("trend").size());
        assertFalse(view.toString().contains("http"), "영상이나 사진 주소가 없어야 한다");
        assertEquals(1, send(h.token, get(links + "?petId=" + h.pet), null).data().get(0).path("accessCount").asInt());

        assertEquals("INVALID_SESSION_STATE", send(h.token, post("/api/v1/sessions/" + planned + "/share-links"), body).code());
        assertEquals("INVALID_SESSION_STATE", send(h.token, post(links), body.replace("" + h.pet, "" + other.pet)).code());
        assertEquals(404, send(other.token, post(links), body).status);
        assertEquals(404, send(other.token, get(links + "?petId=" + h.pet), null).status);
        long id = made.data().path("linkId").asLong();
        assertEquals(404, send(other.token, delete("/api/v1/share-links/" + id), null).status);

        // 다시 분석하는 동안에는 보여 줄 리포트가 없다
        assertEquals(200, send(h.token, post("/api/v1/sessions/" + sid + "/reanalyze"), null).status / 100 * 100);
        assertEquals("REPORT_NOT_READY", send(null, get(open), null).code());

        assertEquals(200, send(h.token, delete("/api/v1/share-links/" + id), null).status);
        assertEquals("LINK_REVOKED", send(null, get(open), null).code());

        // 외출 링크가 남아 있어도 탈퇴한 가족의 자료가 모두 지워진다
        send(h.token, delete("/api/v1/users/me"), "{\"password\":\"" + LOGIN_VALUE + "\"}");
        jdbc.update("update households set deleted_at = '2020-01-01 00:00:00' where deleted_at is not null");
        cleanup.run();
        assertEquals(0, jdbc.queryForObject("select count(*) from share_links where session_id = ?", Integer.class, sid));
        assertEquals(0, jdbc.queryForObject("select count(*) from sessions where id = ?", Integer.class, sid));
    }
}
