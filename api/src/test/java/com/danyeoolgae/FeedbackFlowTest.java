package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.entity.Notification;
import com.danyeoolgae.repository.HouseholdMemberRepository;
import com.danyeoolgae.repository.NotificationRepository;
import com.danyeoolgae.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** P002 사진, P003 삭제, N008 모두 읽음, R009 근거 장면. 파일이 실제로 오가도록 로컬 저장소를 쓴다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.storage.type=local", "spring.datasource.url=jdbc:h2:mem:feedback;MODE=PostgreSQL"})
class FeedbackFlowTest {
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 0, 1};

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;
    @Autowired NotificationRepository notifications;
    @Autowired UserRepository users;
    @Autowired HouseholdMemberRepository members;

    private record Reply(int status, JsonNode body) {
        JsonNode data() { return body.path("data"); }
        String code() { return body.path("code").asText(); }
    }

    private Reply send(String token, MockHttpServletRequestBuilder req, String json) throws Exception {
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return send(token, req);
    }

    private Reply send(String token, MockHttpServletRequestBuilder req) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        var res = mvc.perform(req).andReturn().getResponse();
        return new Reply(res.getStatus(), om.readTree(res.getContentAsString(StandardCharsets.UTF_8)));
    }

    private MockHttpServletResponse raw(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req).andReturn().getResponse();
    }

    private String token(String email) throws Exception {
        String login = "{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"";
        send(null, post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        return send(null, post("/api/v1/auth/login"), login + "}").data().path("accessToken").asText();
    }

    private long pet(String t, String name) throws Exception {
        return send(t, post("/api/v1/pets"), "{\"name\":\"" + name + "\",\"species\":\"DOG\",\"breed\":\"푸들\"}").data().path("petId").asLong();
    }

    private Reply photo(String t, long pet, byte[] body) throws Exception {
        return send(t, put("/api/v1/pets/" + pet + "/photo").contentType(MediaType.IMAGE_PNG).content(body));
    }

    @Test
    void P002_photoIsStoredReplacedAndRemoved() throws Exception {
        String t = token("fb1@example.com");
        long id = pet(t, "보리");
        Reply saved = photo(t, id, PNG);
        assertEquals(200, saved.status);
        String url = saved.data().path("photoUrl").asText();
        assertArrayEquals(PNG, raw(get(url)).getContentAsByteArray());
        assertEquals(url, send(t, get("/api/v1/pets")).data().get(0).path("photoUrl").asText());

        String next = photo(t, id, PNG).data().path("photoUrl").asText();
        assertNotEquals(url, next);
        assertEquals(404, raw(get(url)).getStatus());

        assertTrue(send(t, delete("/api/v1/pets/" + id + "/photo")).data().path("photoUrl").isNull());
        assertEquals(404, raw(get(next)).getStatus());
    }

    @Test
    void P002_rejectsWrongFilesAndOtherHousehold() throws Exception {
        String t = token("fb2@example.com");
        long id = pet(t, "보리");
        assertEquals("UNSUPPORTED_TYPE", photo(t, id, "<svg onload=alert(1)>".getBytes()).code());
        Reply big = photo(t, id, Arrays.copyOf(PNG, 2 * 1024 * 1024 + 1));
        assertEquals(413, big.status);
        assertEquals(404, photo(token("fb3@example.com"), id, PNG).status);
        // 다른 곳을 가리키는 키가 남아 있어도 주소를 만들지 않는다
        jdbc.update("update pets set photo_key = 'sessions/1/video.mp4' where id = ?", id);
        assertTrue(send(t, get("/api/v1/pets/" + id)).data().path("photoUrl").isNull());
    }

    private long analyzed(String t, String petIds, String day, String events) throws Exception {
        long scene = send(t, post("/api/v1/scenes"), "{\"name\":\"거실\"}").data().path("sceneId").asLong();
        long sid = send(t, post("/api/v1/sessions"), "{\"sceneId\":" + scene + ",\"petIds\":[" + petIds
            + "],\"mode\":\"UPLOAD\",\"startedAt\":\"" + day + "T10:00:00\"}").data().path("sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        send(t, post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":5}");
        String partUrl = send(t, post(base + "/part-urls"), "{\"partNumbers\":[1]}").data().at("/urls/0/url").asText();
        String etag = raw(put(java.net.URI.create(partUrl)).content("video".getBytes())).getHeader("ETag");
        assertEquals("ETAG_MISMATCH", send(t, post(base + "/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\"x\"}]}").code());
        assertEquals(200, send(t, post(base + "/complete"),
            om.writeValueAsString(java.util.Map.of("parts", java.util.List.of(java.util.Map.of("partNumber", 1, "etag", etag))))).status);
        String api = "/api/v1/internal/sessions/" + sid;
        raw(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        assertEquals(200, raw(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON)
            .content("{\"idempotencyKey\":\"fb-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":1000,\"events\":["
                + events.replace("KEY", "sessions/" + sid) + "],\"placeStats\":[{\"trackId\":1,\"zone\":\"현관\",\"seconds\":300}]}")).getStatus());
        return sid;
    }

    private static String state(int track, String label, int start, int end, String snapshotKey) {
        return "{\"trackId\":" + track + ",\"type\":\"STATE\",\"label\":\"" + label + "\",\"startSec\":" + start + ",\"endSec\":" + end
            + ",\"zone\":\"현관\"" + (snapshotKey == null ? "" : ",\"snapshotKey\":\"" + snapshotKey + "\"") + "}";
    }

    @Test
    void R009_evidenceAndPreviousAndOtherPlace() throws Exception {
        String t = token("fb4@example.com");
        long id = pet(t, "보리");
        long first = analyzed(t, "" + id, "2026-03-03", state(1, "PACING", 100, 400, "KEY/evidence/a.jpg"));
        long sid = analyzed(t, "" + id, "2026-03-04", state(1, "PACING", 100, 400, "KEY/../9/x.jpg"));
        JsonNode r = send(t, get("/api/v1/sessions/" + sid + "/report")).data();
        assertEquals(700, r.at("/charts/otherSec").asInt());
        assertEquals("2026-03-03T10:00:00", r.at("/comparison/previous/startedAt").asText());
        assertEquals(first, r.at("/comparison/previous/sessionId").asLong());

        JsonNode e = send(t, get("/api/v1/sessions/" + first + "/evidence")).data();
        assertEquals("video", raw(get(e.path("videoUrl").asText())).getContentAsString());
        var part = raw(get(e.path("videoUrl").asText()).header("Range", "bytes=1-2"));
        assertEquals(206, part.getStatus());
        assertEquals("id", part.getContentAsString());
        assertEquals(1, e.path("moments").size());
        assertTrue(e.at("/moments/0/snapshotUrl").asText().endsWith("/sessions/" + first + "/evidence/a.jpg"));
        assertTrue(send(t, get("/api/v1/sessions/" + sid + "/evidence")).data().at("/moments/0/snapshotUrl").isNull());
        assertEquals(404, send(token("fb5@example.com"), get("/api/v1/sessions/" + sid + "/evidence")).status);
    }

    @Test
    void R009_evidenceOfMultiPetSessionUsesAssignedTracks() throws Exception {
        String t = token("fb6@example.com");
        long a = pet(t, "보리"), b = pet(t, "초코");
        long sid = analyzed(t, a + "," + b, "2026-03-03", state(1, "PACING", 100, 400, null) + "," + state(2, "PACING", 500, 900, null));
        String url = "/api/v1/sessions/" + sid;
        assertEquals("PETS_NOT_ASSIGNED", send(t, get(url + "/evidence")).code());
        send(t, put(url + "/tracks/pets"), "{\"assignments\":[{\"trackId\":1,\"petId\":" + a + "},{\"trackId\":2,\"petId\":" + b + "}]}");
        assertEquals(500, send(t, get(url + "/evidence?petId=" + b)).data().at("/moments/0/startSec").asInt());
        assertEquals(100, send(t, get(url + "/evidence?petId=" + a)).data().at("/moments/0/startSec").asInt());
    }

    @Test
    void P003_deletedPetKeepsReportsButCannotGetNewRecords() throws Exception {
        String t = token("fb7@example.com");
        long id = pet(t, "보리");
        long sid = analyzed(t, "" + id, "2026-03-03", state(1, "PACING", 100, 400, null));
        assertEquals(404, send(token("fb8@example.com"), delete("/api/v1/pets/" + id)).status);
        assertEquals(200, send(t, delete("/api/v1/pets/" + id)).status);
        assertEquals("PET_NOT_FOUND", send(t, delete("/api/v1/pets/" + id)).code());

        assertEquals(0, send(t, get("/api/v1/pets")).data().size());
        JsonNode all = send(t, get("/api/v1/pets?includeDeleted=true")).data();
        assertEquals("보리", all.at("/0/name").asText());
        assertTrue(all.at("/0/deleted").asBoolean());
        assertEquals(200, send(t, get("/api/v1/sessions/" + sid + "/report")).status);
        assertEquals(404, send(t, patch("/api/v1/pets/" + id), "{\"name\":\"x\"}").status);
        assertEquals(404, photo(t, id, PNG).status);
        long scene = send(t, post("/api/v1/scenes"), "{\"name\":\"거실\"}").data().path("sceneId").asLong();
        assertEquals(400, send(t, post("/api/v1/sessions"), "{\"sceneId\":" + scene + ",\"petIds\":[" + id + "],\"mode\":\"UPLOAD\"}").status);
    }

    @Test
    void P003_onlyOwnerDeletes() throws Exception {
        String t = token("fb9@example.com");
        long id = pet(t, "보리");
        long user = users.findAll().stream().filter(u -> u.getEmail().equals("fb9@example.com")).findFirst().orElseThrow().getId();
        jdbc.update("update household_members set role = 'MEMBER' where user_id = ?", user);
        assertEquals(403, send(t, delete("/api/v1/pets/" + id)).status);
    }

    @Test
    void N008_readAllTouchesOnlyMyUnread() throws Exception {
        String mine = token("fb10@example.com"), other = token("fb11@example.com");
        for (String email : new String[] {"fb10@example.com", "fb10@example.com", "fb11@example.com"}) {
            long user = users.findAll().stream().filter(u -> u.getEmail().equals(email)).findFirst().orElseThrow().getId();
            notifications.save(new Notification(user, members.findByUserId(user).orElseThrow().getHouseholdId(), "ANALYSIS_DONE", null, null, null, null,
                java.time.LocalDateTime.of(2026, 3, 3, 10, 0)));
        }
        String url = "/api/v1/users/me/notifications";
        assertEquals(2, send(mine, put(url + "/read")).data().path("updated").asInt());
        assertEquals(0, send(mine, put(url + "/read")).data().path("updated").asInt());
        assertEquals(0, send(mine, get(url + "?status=UNREAD")).data().path("totalElements").asInt());
        assertEquals(1, send(other, get(url + "?status=UNREAD")).data().path("totalElements").asInt());
    }

    @Test
    void M001_onboardingFinishesAfterPetAndNickname() throws Exception {
        String login = "{\"email\":\"fb12@example.com\",\"password\":\"Passw0rd!\"}";
        Reply signed = send(null, post("/api/v1/auth/signup"), login);
        assertEquals(201, signed.status);
        String t = send(null, post("/api/v1/auth/login"), login).data().path("accessToken").asText();
        String url = "/api/v1/users/me";
        JsonNode before = send(t, get(url)).data();
        assertTrue(before.path("nickname").isNull());
        assertFalse(before.path("onboarded").asBoolean());

        long id = pet(t, "보리");
        assertFalse(send(t, get(url)).data().path("onboarded").asBoolean());
        for (String bad : new String[] {"", "   ", " 준 ", "열두자를넘기는아주긴닉네임"}) {
            assertEquals(400, send(t, patch(url), om.writeValueAsString(java.util.Map.of("nickname", bad))).status, bad);
        }
        JsonNode done = send(t, patch(url), "{\"nickname\":\" 준호 \"}").data();
        assertEquals("준호", done.path("nickname").asText());
        assertTrue(done.path("onboarded").asBoolean());

        send(t, delete("/api/v1/pets/" + id));
        assertTrue(send(t, get(url)).data().path("onboarded").asBoolean());
        assertEquals(401, send(null, get(url)).status);
    }

    @Test
    void localStorageStaysInsideItsFolder() throws Exception {
        assertNotEquals(200, raw(get(java.net.URI.create("/api/v1/local-storage/..%2F..%2Fetc%2Fpasswd"))).getStatus());
        assertNotEquals(200, raw(put(java.net.URI.create("/api/v1/local-storage/%2E%2E/x")).content("x")).getStatus());
    }

    @Test
    void M001_messageToTheDeveloperIsStoredWithTheUser() throws Exception {
        String t = token("say@example.com"), url = "/api/v1/users/me/feedback";
        long me = send(t, get("/api/v1/users/me")).data().path("userId").asLong();
        assertEquals(401, send(null, post(url), "{\"content\":\"안녕\"}").status);
        assertEquals(400, send(t, post(url), "{\"content\":\"  \"}").status);
        assertEquals(400, send(t, post(url), "{\"content\":\"" + "가".repeat(2001) + "\"}").status);
        assertEquals(201, send(t, post(url), "{\"content\":\" 잘 쓰고 있어요 \"}").status);
        assertEquals("잘 쓰고 있어요", jdbc.queryForObject("select content from feedbacks where user_id = ?", String.class, me));
        for (int i = 0; i < 9; i++) assertEquals(201, send(t, post(url), "{\"content\":\"" + i + "\"}").status);
        assertEquals(429, send(t, post(url), "{\"content\":\"열한 번째\"}").status);
    }
}
