package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.infra.storage.FakeVideoStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** E001 기간 리포트의 대표 장면과 공유 링크. 밖으로 나가는 사진이라 소유자가 고른 것만 보이는지 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReportClipTest {
    private static final String LOGIN_VALUE = "Aa1!" + java.util.UUID.randomUUID();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;
    private String token;
    private long scene, pet;

    private JsonNode send(MockHttpServletRequestBuilder req, String json) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return om.readTree(mvc.perform(req).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private void home(String email) throws Exception {
        token = null;
        String login = "{\"email\":\"" + email + "\",\"password\":\"" + LOGIN_VALUE + "\"";
        send(post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        token = send(post("/api/v1/auth/login"), login + "}").at("/data/accessToken").asText();
        scene = send(post("/api/v1/scenes"), "{\"name\":\"거실\"}").at("/data/sceneId").asLong();
        pet = send(post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").at("/data/petId").asLong();
    }

    /** 불안하면 1분 뒤부터 현관에서 서성이고, 아니면 러그에서 쉰다. */
    private long visit(int day, boolean anxious, boolean captured) throws Exception {
        long sid = send(post("/api/v1/sessions"), "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\",\"startedAt\":\"2026-03-"
            + String.format("%02d", day) + "T23:30:00\"}").at("/data/sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = send(post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").at("/data/uploadId").asText();
        send(post(base + "/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}");
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        assertEquals(200, mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON)
            .content("{\"idempotencyKey\":\"rc-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":1200,\"tracks\":[{\"trackId\":1,\"distance\":"
                + (anxious ? 300 : 1) + ",\"turns\":" + (anxious ? 600 : 1) + "}],\"events\":[" + event(sid, "WALKING", 0, 60, "거실", captured) + ","
                + event(sid, anxious ? "PACING" : "LYING", 60, 1200, anxious ? "현관" : "러그", captured) + "]}")).andReturn().getResponse().getStatus());
        return sid;
    }

    private static String event(long sid, String label, int from, int to, String zone, boolean captured) {
        return "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"" + label + "\",\"startSec\":" + from + ",\"endSec\":" + to + ",\"zone\":\"" + zone + "\""
            + (captured ? ",\"snapshotKey\":\"sessions/" + sid + "/evidence/1-" + from + ".jpg\"" : "") + "}";
    }

    private long report(int from, int to) throws Exception {
        return send(post("/api/v1/pets/" + pet + "/reports"), "{\"fromDate\":\"2026-03-" + String.format("%02d", from) + "\",\"toDate\":\"2026-03-"
            + String.format("%02d", to) + "\"}").at("/data/reportId").asLong();
    }

    private JsonNode clips(long report) throws Exception { return send(get("/api/v1/reports/" + report), null).at("/data/clips"); }

    private JsonNode link(long report, String body) throws Exception { return send(post("/api/v1/reports/" + report + "/share-links"), body); }

    /** 로그인하지 않은 사람이 여는 화면. */
    private JsonNode open(JsonNode link) throws Exception {
        String url = link.at("/data/url").asText(), mine = token;
        token = null;
        JsonNode view = send(get("/api/v1/share/" + url.substring(url.lastIndexOf('/') + 1)), null).path("data");
        token = mine;
        return view;
    }

    private static List<Long> ids(JsonNode clips) { return clips.findValues("sessionId").stream().map(JsonNode::asLong).toList(); }

    @Test
    void E001_picksOneSceneForEachOuting() throws Exception {
        home("clip1@example.com");
        long calm = visit(2, false, true);
        visit(3, false, false); // 캡처가 없다
        long uneasy = visit(5, true, true); // 끝 날짜의 밤에 시작한 외출도 들어간다
        visit(6, true, true); // 기간 밖
        JsonNode clips = clips(report(1, 5));
        assertEquals(List.of(calm, uneasy), ids(clips));
        assertEquals("CALM", clips.at("/0/scene/reason").asText());
        assertEquals("ONSET", clips.at("/1/scene/reason").asText());
        assertEquals("현관", clips.at("/1/scene/zone").asText());
        assertEquals("fake://sessions/" + uneasy + "/evidence/1-60.jpg", clips.at("/1/scene/imageUrl").asText());

        for (int day = 10; day < 17; day++) visit(day, day == 16, true);
        long many = report(9, 20);
        clips = clips(many);
        assertEquals(6, clips.size());
        assertEquals(7, send(get("/api/v1/reports/" + many + "/clips"), null).path("data").size(), "더보기에는 외출마다 하나씩 모두 나온다");
        assertEquals("2026-03-16T23:30:00", clips.at("/5/scene/startedAt").asText(), "불안지수가 가장 높은 외출은 빠지지 않는다");
    }

    @Test
    void E001_E002_linkShowsOnlyScenesTheOwnerChose() throws Exception {
        home("clip2@example.com");
        long a = visit(2, false, true), b = visit(3, true, true);
        long report = report(1, 9);
        assertEquals(0, open(link(report, "{\"expiresInDays\":7,\"scope\":\"SUMMARY\"}")).path("clips").size());
        assertEquals(0, open(link(report, "{\"expiresInDays\":7,\"scope\":\"SUMMARY\",\"clipSessionIds\":[" + b + "]}")).path("clips").size());

        JsonNode link = link(report, "{\"expiresInDays\":7,\"scope\":\"SUMMARY_WITH_CLIPS\",\"clipSessionIds\":[" + b + "]}");
        JsonNode view = open(link);
        assertEquals(1, view.path("clips").size());
        assertEquals("2026-03-03T23:30:00", view.at("/clips/0/startedAt").asText());
        assertTrue(view.findValues("sessionId").isEmpty(), "식별자를 넣지 않는다");
        assertFalse(view.toString().contains(".mp4"), "영상 주소를 넣지 않는다");

        // 링크를 만든 뒤 올린 외출은 보이지 않고, 리포트에 없는 외출은 고를 수 없다
        long later = visit(4, true, true), outside = visit(20, true, true);
        assertEquals(1, open(link).path("clips").size());
        assertEquals("CLIPS_CHANGED", link(report, "{\"expiresInDays\":7,\"scope\":\"SUMMARY_WITH_CLIPS\",\"clipSessionIds\":[" + a + "," + outside + "]}").path("code").asText());
        assertEquals(List.of(a, b, later), ids(clips(report)));

        // 보호자가 고쳐서 장면이 달라지면 소유자가 보지 못한 사진이라 뺀다. 되돌리면 다시 보인다
        String corrections = "/api/v1/sessions/" + b + "/corrections";
        send(put(corrections), "{\"items\":[{\"startSec\":60,\"endSec\":300,\"actual\":\"REST\"}]}");
        assertEquals(0, open(link).path("clips").size());
        send(put(corrections), "{\"items\":[]}");
        assertEquals(1, open(link).path("clips").size());

        // 보관 기간이 지나 사진을 지우면 링크에서도 사라진다
        jdbc.update("update sessions set files_deleted_at = current_timestamp where id = ?", b);
        assertEquals(0, open(link).path("clips").size());
    }

    @Test
    void E001_anotherHomeCannotUseMyScenes() throws Exception {
        home("clip3@example.com");
        long mine = visit(2, true, true);
        long myReport = report(1, 9);
        assertEquals(2, send(get("/api/v1/sessions/" + mine + "/scenes"), null).at("/data/scenes").size());
        home("clip4@example.com");
        assertTrue(send(get("/api/v1/sessions/" + mine + "/scenes"), null).path("data").isNull());
        assertTrue(send(get("/api/v1/reports/" + myReport + "/clips"), null).path("data").isNull());
        visit(2, true, true);
        assertEquals("CLIPS_CHANGED", link(report(1, 9), "{\"expiresInDays\":7,\"scope\":\"SUMMARY_WITH_CLIPS\",\"clipSessionIds\":[" + mine + "]}").path("code").asText());
    }
}
