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
class ReportFlowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;

    private JsonNode body(ResultActions a) throws Exception { return om.readTree(a.andReturn().getResponse().getContentAsString()); }

    private ResultActions call(String t, String url, String json) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private void analyze(long sid, String key, int doorSec) throws Exception {
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token")).andExpect(status().isOk());
        String res = "{\"idempotencyKey\":\"" + key + "\",\"modelVersion\":\"v1\",\"durationSec\":1800,"
            + "\"tracks\":[{\"trackId\":1,\"distance\":10,\"turns\":20}],"
            + "\"events\":[{\"trackId\":1,\"type\":\"STATE\",\"label\":\"PACING\",\"startSec\":0,\"endSec\":" + doorSec + ",\"zone\":\"현관\"},"
            + "{\"trackId\":1,\"type\":\"STATE\",\"label\":\"LYING\",\"startSec\":" + doorSec + ",\"endSec\":1800,\"zone\":\"러그\"}],"
            + "\"placeStats\":[{\"trackId\":1,\"zone\":\"현관\",\"seconds\":" + doorSec + "},{\"trackId\":1,\"zone\":\"러그\",\"seconds\":" + (1800 - doorSec) + "}]}";
        mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token")
            .contentType(MediaType.APPLICATION_JSON).content(res)).andExpect(status().isOk());
    }

    private long session(String t, long scene, long pet) throws Exception {
        long sid = body(call(t, "/api/v1/sessions", "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\"}")).at("/data/sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = body(call(t, base, "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}")).at("/data/uploadId").asText();
        call(t, base + "/complete", "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}").andExpect(status().isOk());
        return sid;
    }

    @Test
    void learningThenBaselineAndComparison() throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"r1@example.com\",\"password\":\"Passw0rd!\",\"nickname\":\"준호\"}"));
        String t = body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"r1@example.com\",\"password\":\"Passw0rd!\"}"))).at("/data/accessToken").asText();
        long scene = body(call(t, "/api/v1/scenes", "{\"name\":\"거실\"}")).at("/data/sceneId").asLong();
        long pet = body(call(t, "/api/v1/pets", "{\"name\":\"보리\",\"species\":\"DOG\"}")).at("/data/petId").asLong();

        long s1 = session(t, scene, pet);
        mvc.perform(get("/api/v1/sessions/" + s1 + "/report").header("Authorization", "Bearer " + t))
            .andExpect(status().isConflict()); // 분석 전에는 리포트가 없다
        analyze(s1, "a1", 120);
        mvc.perform(get("/api/v1/sessions/" + s1 + "/report").header("Authorization", "Bearer " + t))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.learning").value(true))
            .andExpect(jsonPath("$.data.comparison.previousSessionId").doesNotExist())
            .andExpect(jsonPath("$.data.disclaimer").exists());

        long s2 = session(t, scene, pet); analyze(s2, "a2", 120);
        long s3 = session(t, scene, pet); analyze(s3, "a3", 130);
        long s4 = session(t, scene, pet); analyze(s4, "a4", 900); // 평소보다 현관 체류가 크게 늘어난 날

        mvc.perform(get("/api/v1/sessions/" + s4 + "/report").header("Authorization", "Bearer " + t))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.learning").value(false)) // 4회째부터 본인 기준선
            .andExpect(jsonPath("$.data.comparison.previousSessionId").value(s3))
            .andExpect(jsonPath("$.data.comparison.changes[0].note").value("체류 시간 증가"))
            .andExpect(jsonPath("$.data.charts.metrics[2].baseline").exists());
        // 프로필 카드 요약과 근거 장면
        mvc.perform(get("/api/v1/pets/insights").header("Authorization", "Bearer " + t)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].petId").value(pet)).andExpect(jsonPath("$.data[0].sessions").value(4))
            .andExpect(jsonPath("$.data[0].avgCalmAfterSec").value(318)).andExpect(jsonPath("$.data[0].favoriteZone").value("러그"));
        mvc.perform(get("/api/v1/sessions/" + s1 + "/evidence").header("Authorization", "Bearer " + t)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.moments.length()").value(2)).andExpect(jsonPath("$.data.zones.length()").value(0))
            .andExpect(jsonPath("$.data.timeline[1].kind").value("REST")).andExpect(jsonPath("$.data.timeline[1].endSec").value(1800));
        JsonNode r3 = body(mvc.perform(get("/api/v1/sessions/" + s3 + "/summary").header("Authorization", "Bearer " + t)));
        JsonNode r4 = body(mvc.perform(get("/api/v1/sessions/" + s4 + "/summary").header("Authorization", "Bearer " + t)));
        org.junit.jupiter.api.Assertions.assertTrue(r4.at("/data/anxietyIndex").asInt() > r3.at("/data/anxietyIndex").asInt());
    }

    @Test
    void noRecognizedBehaviorIsUnknownNotScored() throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"r2@example.com\",\"password\":\"Passw0rd!\",\"nickname\":\"준호\"}"));
        String t = body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"r2@example.com\",\"password\":\"Passw0rd!\"}"))).at("/data/accessToken").asText();
        long scene = body(call(t, "/api/v1/scenes", "{\"name\":\"거실\"}")).at("/data/sceneId").asLong();
        long pet = body(call(t, "/api/v1/pets", "{\"name\":\"콩이\",\"species\":\"DOG\"}")).at("/data/petId").asLong();
        mvc.perform(get("/api/v1/pets/insights").header("Authorization", "Bearer " + t))
            .andExpect(jsonPath("$.data[0].sessions").value(0)).andExpect(jsonPath("$.data[0].favoriteZone").doesNotExist());
        long sid = session(t, scene, pet);
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON)
            .content("{\"idempotencyKey\":\"z1\",\"modelVersion\":\"v1\",\"durationSec\":600}")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/sessions/" + sid + "/summary").header("Authorization", "Bearer " + t))
            .andExpect(jsonPath("$.data.grade").value("UNKNOWN")).andExpect(jsonPath("$.data.anxietyIndex").doesNotExist())
            .andExpect(jsonPath("$.data.suggestion.type").value("NONE"));
    }
}
