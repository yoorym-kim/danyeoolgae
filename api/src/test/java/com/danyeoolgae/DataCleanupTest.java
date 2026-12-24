package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.infra.storage.VideoStorage;
import com.danyeoolgae.service.DataCleanup;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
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

/** M003 탈퇴, S008 영상 보관 기간. 파일이 실제로 지워지는지 로컬 저장소로 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.storage.type=local", "app.retention.initial-delay-ms=3600000",
    "spring.datasource.url=jdbc:h2:mem:cleanup;MODE=PostgreSQL"})
class DataCleanupTest {
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 0, 1};
    private static final String ME = "/api/v1/users/me";
    private static final String LOGIN_VALUE = "Aa1!" + java.util.UUID.randomUUID();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataCleanup cleanup;
    @SpyBean VideoStorage storage;

    private record Reply(int status, JsonNode body) {
        JsonNode data() { return body.path("data"); }
        String code() { return body.path("code").asText(); }
    }
    private record Home(String token, String refresh, long pet, long scene) {}

    private Reply send(String token, MockHttpServletRequestBuilder req, Object json) throws Exception {
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsString(json));
        if (token != null) req.header("Authorization", "Bearer " + token);
        var res = mvc.perform(req).andReturn().getResponse();
        return new Reply(res.getStatus(), om.readTree(res.getContentAsString(StandardCharsets.UTF_8)));
    }

    private int fileStatus(String url) throws Exception { return mvc.perform(get(url)).andReturn().getResponse().getStatus(); }

    private Map<String, String> login(String email) { return Map.of("email", email, "password", LOGIN_VALUE); }

    private Home home(String email) throws Exception {
        assertEquals(201, send(null, post("/api/v1/auth/signup"), login(email)).status);
        JsonNode tokens = send(null, post("/api/v1/auth/login"), login(email)).data();
        String t = tokens.path("accessToken").asText();
        long pet = send(t, post("/api/v1/pets"), Map.of("name", "보리", "species", "DOG")).data().path("petId").asLong();
        long scene = send(t, post("/api/v1/scenes"), Map.of("name", "거실")).data().path("sceneId").asLong();
        return new Home(t, tokens.path("refreshToken").asText(), pet, scene);
    }

    private long uploaded(Home h) throws Exception {
        long sid = send(h.token, post("/api/v1/sessions"), Map.of("sceneId", h.scene, "petIds", List.of(h.pet), "mode", "UPLOAD",
            "startedAt", "2026-03-03T10:00:00")).data().path("sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        send(h.token, post(base), Map.of("contentType", "video/mp4", "sizeBytes", 5));
        String url = send(h.token, post(base + "/part-urls"), Map.of("partNumbers", List.of(1))).data().at("/urls/0/url").asText();
        String etag = mvc.perform(put(java.net.URI.create(url)).content("video".getBytes())).andReturn().getResponse().getHeader("ETag");
        assertEquals(200, send(h.token, post(base + "/complete"), Map.of("parts", List.of(Map.of("partNumber", 1, "etag", etag)))).status);
        return sid;
    }

    private Reply worker(long sid, String path, Object json) throws Exception {
        return send(null, post("/api/v1/internal/sessions/" + sid + path).header("X-Worker-Token", "test-worker-token"), json);
    }

    private long analyzed(Home h) throws Exception {
        long sid = uploaded(h);
        worker(sid, "/analysis-start", null);
        String shot = "sessions/" + sid + "/evidence/a.jpg";
        storage.put(shot, "image/jpeg", new byte[] {1});
        assertEquals(200, worker(sid, "/analysis-result", Map.of("idempotencyKey", "dc-" + sid, "modelVersion", "v1", "durationSec", 1000,
            "events", List.of(Map.of("trackId", 1, "type", "STATE", "label", "PACING", "startSec", 100, "endSec", 400, "zone", "현관", "snapshotKey", shot)))).status);
        return sid;
    }

    private void age(String table, String column, long id, int days) {
        jdbc.update("update " + table + " set " + column + " = ? where id = ?", Timestamp.valueOf(LocalDateTime.now().minusDays(days)), id);
    }

    private int count(String sql, Object... args) { return jdbc.queryForObject(sql, Integer.class, args); }

    private long householdOf(long pet) { return jdbc.queryForObject("select household_id from pets where id = ?", Long.class, pet); }

    @Test
    void S008_expiredVideoIsDeletedButReportStays() throws Exception {
        Home h = home("dc1@example.com");
        long old = analyzed(h), recent = analyzed(h);
        String evidence = "/api/v1/sessions/" + old + "/evidence";
        JsonNode before = send(h.token, get(evidence), null).data();
        assertFalse(before.path("videoDeleted").asBoolean());
        String video = before.path("videoUrl").asText(), shot = before.at("/moments/0/snapshotUrl").asText();
        assertEquals(200, fileStatus(shot));

        age("sessions", "created_at", old, 29);
        cleanup.run();
        assertEquals(200, fileStatus(video));
        age("sessions", "created_at", old, 31);
        cleanup.run();
        assertEquals(404, fileStatus(video));
        assertEquals(404, fileStatus(shot));

        JsonNode after = send(h.token, get(evidence), null).data();
        assertTrue(after.path("videoDeleted").asBoolean());
        assertTrue(after.path("videoUrl").isNull());
        assertTrue(after.at("/moments/0/snapshotUrl").isNull());
        assertEquals(100, after.at("/moments/0/startSec").asInt());
        assertEquals(200, send(h.token, get("/api/v1/sessions/" + old + "/report"), null).status);
        assertFalse(send(h.token, get("/api/v1/sessions/" + recent + "/evidence"), null).data().path("videoUrl").isNull());
    }

    @Test
    void S003_cancelledSessionIsHiddenAndLaterDeleted() throws Exception {
        Home h = home("dc-cancel@example.com");
        long done = uploaded(h);
        long[] planned = new long[3];
        for (int i = 0; i < 3; i++) {
            planned[i] = send(h.token, post("/api/v1/sessions"), Map.of("sceneId", h.scene, "petIds", List.of(h.pet), "mode", "UPLOAD")).data().path("sessionId").asLong();
            send(h.token, post("/api/v1/sessions/" + planned[i] + "/upload"), Map.of("contentType", "video/mp4", "sizeBytes", 5));
        }
        assertEquals(200, send(h.token, delete("/api/v1/sessions/" + planned[0] + "/upload"), null).status);
        JsonNode list = send(h.token, get("/api/v1/sessions"), null).data();
        assertEquals(3, list.path("totalElements").asInt()); // 취소한 것만 빠지고 올리는 중인 것은 보인다
        assertFalse(list.path("items").findValuesAsText("sessionId").contains(String.valueOf(planned[0])));

        age("sessions", "created_at", planned[0], 5);
        age("sessions", "created_at", planned[1], 5);
        age("sessions", "created_at", planned[2], 3);
        age("sessions", "created_at", done, 5);
        cleanup.run();
        assertEquals(0, count("select count(*) from sessions where id in (?, ?)", planned[0], planned[1]));
        assertEquals(2, count("select count(*) from sessions where id in (?, ?)", planned[2], done));
        assertEquals(404, send(h.token, get("/api/v1/sessions/" + planned[1]), null).status);
    }

    @Test
    void S008_failedDeletionIsRetried() throws Exception {
        Home h = home("dc2@example.com");
        long broken = analyzed(h), fine = analyzed(h);
        age("sessions", "created_at", broken, 31);
        age("sessions", "created_at", fine, 31);
        doThrow(new IllegalStateException("저장소 오류")).when(storage).deletePrefix(startsWith("sessions/" + broken + "/"));
        cleanup.run();
        assertEquals(1, count("select count(*) from sessions where id in (?, ?) and files_deleted_at is not null", broken, fine));
        reset(storage);
        cleanup.run();
        assertEquals(2, count("select count(*) from sessions where id in (?, ?) and files_deleted_at is not null", broken, fine));
    }

    @Test
    void M003_withdrawalClosesAccountAndDeletesFilesNow() throws Exception {
        Home h = home("dc3@example.com"), other = home("dc4@example.com");
        long sid = analyzed(h), otherSid = analyzed(other), running = uploaded(h);
        assertEquals(200, send(h.token, put("/api/v1/sessions/" + sid + "/corrections"),
            Map.of("items", List.of(Map.of("startSec", 100, "endSec", 400, "actual", "REST")))).status);
        worker(running, "/analysis-start", null);
        assertEquals(201, send(h.token, post(ME + "/feedback"), Map.of("content", "잘 쓰고 있어요")).status);
        String photo = send(h.token, put("/api/v1/pets/" + h.pet + "/photo").contentType(MediaType.IMAGE_PNG).content(PNG), null).data().path("photoUrl").asText();
        String video = send(h.token, get("/api/v1/sessions/" + sid + "/evidence"), null).data().path("videoUrl").asText();
        String otherVideo = send(other.token, get("/api/v1/sessions/" + otherSid + "/evidence"), null).data().path("videoUrl").asText();
        long report = send(h.token, post("/api/v1/pets/" + h.pet + "/reports"), Map.of("fromDate", "2026-03-01", "toDate", "2026-03-08")).data().path("reportId").asLong();
        String link = send(h.token, post("/api/v1/reports/" + report + "/share-links"), Map.of("expiresInDays", 7, "scope", "SUMMARY")).data().path("url").asText();
        String share = "/api/v1/share/" + link.substring(link.lastIndexOf('/') + 1);
        assertEquals(200, send(null, get(share), null).status);

        Reply wrong = send(h.token, delete(ME), Map.of("password", "Wrong1234!"));
        assertEquals(400, wrong.status);
        assertEquals("INVALID_CREDENTIALS", wrong.code());
        assertEquals(200, fileStatus(video));

        assertEquals(200, send(h.token, delete(ME), Map.of("password", LOGIN_VALUE)).status);
        assertEquals(404, fileStatus(video));
        assertEquals(404, fileStatus(photo));
        assertEquals(401, send(h.token, get(ME), null).status);
        assertEquals(401, send(null, post("/api/v1/auth/refresh"), Map.of("refreshToken", h.refresh)).status);
        assertEquals(401, send(null, post("/api/v1/auth/login"), login("dc3@example.com")).status);
        assertEquals("EMAIL_WITHDRAWN", send(null, post("/api/v1/auth/signup"), login("dc3@example.com")).code());
        assertEquals("LINK_REVOKED", send(null, get(share), null).code());
        assertEquals(404, worker(running, "/analysis-start", null).status);
        assertEquals(200, fileStatus(otherVideo));
        assertEquals(200, send(other.token, get(ME), null).status);

        // 분석 중이던 워커가 탈퇴 뒤에 캡처를 올려도 다음 정리에서 지운다
        long household = householdOf(h.pet);
        cleanup.run();
        assertEquals(1, count("select count(*) from feedbacks"));
        String late = "sessions/" + running + "/evidence/late.jpg";
        storage.put(late, "image/jpeg", new byte[] {1});
        age("households", "deleted_at", household, 29);
        cleanup.run();
        assertEquals(404, fileStatus(storage.presignGet(late, 60)));
        assertEquals(1, count("select count(*) from households where id = ?", household));

        age("households", "deleted_at", household, 31);
        cleanup.run();
        assertEquals(0, count("select count(*) from households where id = ?", household));
        assertEquals(0, count("select count(*) from users where email = 'dc3@example.com'"));
        assertEquals(0, count("select count(*) from feedbacks"));
        assertEquals(200, send(other.token, get("/api/v1/sessions/" + otherSid + "/report"), null).status);
        assertEquals(201, send(null, post("/api/v1/auth/signup"), login("dc3@example.com")).status);
    }

    @Test
    void M003_accountRowsStayUntilFilesAreGone() throws Exception {
        Home h = home("dc5@example.com");
        analyzed(h);
        long household = householdOf(h.pet);
        doThrow(new IllegalStateException("저장소 오류")).when(storage).deletePrefix(startsWith("sessions/"));
        assertEquals(200, send(h.token, delete(ME), Map.of("password", LOGIN_VALUE)).status);
        age("households", "deleted_at", household, 31);
        cleanup.run();
        assertEquals(1, count("select count(*) from households where id = ?", household));
        reset(storage);
        cleanup.run();
        assertEquals(0, count("select count(*) from households where id = ?", household));
    }
}
