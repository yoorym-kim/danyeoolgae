package com.danyeoolgae;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.danyeoolgae.entity.SessionStatus;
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
import org.junit.jupiter.api.Assertions;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SessionUploadFlowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;

    private JsonNode body(ResultActions a) throws Exception {
        return om.readTree(a.andReturn().getResponse().getContentAsString());
    }

    private String token(String email) throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\",\"nickname\":\"준호\"}")).andExpect(status().isCreated());
        return body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"}"))).at("/data/accessToken").asText();
    }

    private ResultActions call(String t, String url, String json) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private long id(ResultActions a, String path) throws Exception { return body(a).at(path).asLong(); }

    /** 장면+구역+반려동물+세션을 만들고 sessionId를 돌려준다. */
    private long newSession(String t) throws Exception {
        long scene = id(call(t, "/api/v1/scenes", "{\"name\":\"거실 캠\"}").andExpect(status().isCreated()), "/data/sceneId");
        mvc.perform(put("/api/v1/scenes/" + scene + "/zones").header("Authorization", "Bearer " + t)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"zones\":[{\"name\":\"현관\",\"polygon\":[[0.1,0.5],[0.4,0.5],[0.4,0.9],[0.1,0.9]],\"origin\":\"MANUAL\"}]}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.zoneCount").value(1));
        long pet = id(call(t, "/api/v1/pets", "{\"name\":\"보리\",\"species\":\"DOG\"}"), "/data/petId");
        return id(call(t, "/api/v1/sessions", "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\"}")
            .andExpect(status().isCreated()).andExpect(jsonPath("$.data.status").value("PLANNED")), "/data/sessionId");
    }

    @Test
    void multipartUploadHappyPathIsIdempotent() throws Exception {
        String t = token("u1@example.com");
        long sid = newSession(t);
        String base = "/api/v1/sessions/" + sid + "/upload";
        // 25MB → 10MB 파트 3개
        JsonNode start = body(call(t, base, "{\"contentType\":\"video/mp4\",\"sizeBytes\":26214400}").andExpect(status().isCreated()));
        Assertions.assertEquals(3, start.at("/data/totalParts").asInt());
        String uploadId = start.at("/data/uploadId").asText();

        call(t, base + "/part-urls", "{\"partNumbers\":[1,2,3]}").andExpect(status().isOk()).andExpect(jsonPath("$.data.urls.length()").value(3));
        call(t, base + "/part-urls", "{\"partNumbers\":[4]}").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PART_NUMBER"));

        call(t, base + "/complete", "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}")
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PART_MISSING"));
        String bad = "{\"parts\":[{\"partNumber\":1,\"etag\":\"x\"},{\"partNumber\":2,\"etag\":\"x\"},{\"partNumber\":3,\"etag\":\"x\"}]}";
        call(t, base + "/complete", bad).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("ETAG_MISMATCH"));

        String ok = "{\"parts\":[" + String.join(",", java.util.stream.IntStream.rangeClosed(1, 3).mapToObj(n ->
            "{\"partNumber\":" + n + ",\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, n) + "\"}").toList()) + "]}";
        call(t, base + "/complete", ok).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("ENDED")).andExpect(jsonPath("$.data.duplicate").value(false));
        call(t, base + "/complete", ok).andExpect(status().isOk()).andExpect(jsonPath("$.data.duplicate").value(true));
        // 끝난 세션에는 새 업로드를 시작할 수 없다
        call(t, base, "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("INVALID_SESSION_STATE"));
        mvc.perform(get("/api/v1/sessions?status=ENDED").header("Authorization", "Bearer " + t))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(1));
    }

    @Test
    void validationAndAccessControl() throws Exception {
        String t1 = token("u2@example.com");
        String t2 = token("u3@example.com");
        long sid = newSession(t1);
        String base = "/api/v1/sessions/" + sid + "/upload";
        call(t1, base, "{\"contentType\":\"video/avi\",\"sizeBytes\":1000}").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("UNSUPPORTED_TYPE"));
        call(t1, base, "{\"contentType\":\"video/mp4\",\"sizeBytes\":6000000000}").andExpect(status().isPayloadTooLarge());
        call(t2, base, "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").andExpect(status().isNotFound());
        mvc.perform(delete(base).header("Authorization", "Bearer " + t1)).andExpect(status().isNotFound());
        call(t1, base, "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").andExpect(status().isCreated());
        mvc.perform(delete(base).header("Authorization", "Bearer " + t1)).andExpect(status().isOk());
        // 잘못된 폴리곤
        long scene = id(call(t1, "/api/v1/scenes", "{\"name\":\"침실\"}"), "/data/sceneId");
        mvc.perform(put("/api/v1/scenes/" + scene + "/zones").header("Authorization", "Bearer " + t1).contentType(MediaType.APPLICATION_JSON)
            .content("{\"zones\":[{\"name\":\"x\",\"polygon\":[[0,0],[1,1]]}]}")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_POLYGON"));
    }

    @Test
    void stateMachineRules() {
        Assertions.assertTrue(SessionStatus.PLANNED.canMoveTo(SessionStatus.ENDED));
        Assertions.assertTrue(SessionStatus.ANALYZING.canMoveTo(SessionStatus.FAILED));
        Assertions.assertTrue(SessionStatus.FAILED.canMoveTo(SessionStatus.ANALYZING));
        Assertions.assertFalse(SessionStatus.ENDED.canMoveTo(SessionStatus.PLANNED));
        Assertions.assertFalse(SessionStatus.ANALYZED.canMoveTo(SessionStatus.ANALYZING));
    }
}
