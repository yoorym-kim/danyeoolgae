package com.danyeoolgae;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SessionEventsTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;

    private JsonNode body(ResultActions a) throws Exception { return om.readTree(a.andReturn().getResponse().getContentAsString()); }

    private ResultActions call(String t, String url, String json) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions events(String t, long sid, String query) throws Exception {
        return mvc.perform(get("/api/v1/sessions/" + sid + "/events" + query).header("Authorization", "Bearer " + t));
    }

    private String login(String email) throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\",\"nickname\":\"준호\"}"));
        return body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"}"))).at("/data/accessToken").asText();
    }

    private long uploadedSession(String t) throws Exception {
        long scene = body(call(t, "/api/v1/scenes", "{\"name\":\"거실\"}")).at("/data/sceneId").asLong();
        long pet = body(call(t, "/api/v1/pets", "{\"name\":\"보리\",\"species\":\"DOG\"}")).at("/data/petId").asLong();
        long sid = body(call(t, "/api/v1/sessions", "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\"}")).at("/data/sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = body(call(t, base, "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}")).at("/data/uploadId").asText();
        call(t, base + "/complete", "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}").andExpect(status().isOk());
        return sid;
    }

    private void analyze(long sid) throws Exception {
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token")).andExpect(status().isOk());
        // 저장 순서와 시간순이 다른 결과
        String res = "{\"idempotencyKey\":\"ev-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":600,\"events\":["
            + "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"LYING\",\"startSec\":120,\"endSec\":600},"
            + "{\"trackId\":1,\"type\":\"ABNORMAL\",\"startSec\":60,\"endSec\":90},"
            + "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"PACING\",\"startSec\":0,\"endSec\":120,\"zone\":\"현관\"}]}";
        mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token")
            .contentType(MediaType.APPLICATION_JSON).content(res)).andExpect(status().isOk());
    }

    @Test
    void timelineIsOrderedByTimeAndFilteredByType() throws Exception {
        String t = login("ev1@example.com");
        long sid = uploadedSession(t);
        events(t, sid, "").andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("INVALID_SESSION_STATE"));
        analyze(sid);

        events(t, sid, "").andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data.length()").value(3))
            .andExpect(jsonPath("$.data[0].trackId").value(1))
            .andExpect(jsonPath("$.data[0].type").value("STATE"))
            .andExpect(jsonPath("$.data[0].label").value("PACING"))
            .andExpect(jsonPath("$.data[0].startSec").value(0))
            .andExpect(jsonPath("$.data[0].endSec").value(120))
            .andExpect(jsonPath("$.data[0].zone").value("현관"))
            .andExpect(jsonPath("$.data[1].type").value("ABNORMAL"))
            .andExpect(jsonPath("$.data[1].label").isEmpty())
            .andExpect(jsonPath("$.data[1].zone").isEmpty())
            .andExpect(jsonPath("$.data[2].startSec").value(120));
        events(t, sid, "?type=ABNORMAL").andExpect(jsonPath("$.data.length()").value(1))
            .andExpect(jsonPath("$.data[0].startSec").value(60));
        events(t, sid, "?type=STATE").andExpect(jsonPath("$.data.length()").value(2));
        events(t, sid, "?type=OTHER").andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    void otherHouseholdCannotRead() throws Exception {
        String owner = login("ev2@example.com");
        long sid = uploadedSession(owner);
        analyze(sid);
        events(login("ev3@example.com"), sid, "").andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
    }

    @Test
    void appearsInOpenApiDocs() throws Exception {
        mvc.perform(get("/api/v1/docs")).andExpect(status().isOk())
            .andExpect(jsonPath("$.paths['/api/v1/sessions/{id}/events'].get").exists());
    }
}
