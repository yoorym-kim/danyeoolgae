package com.danyeoolgae;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.danyeoolgae.infra.storage.FakeVideoStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ShareLinkTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;

    private JsonNode body(ResultActions a) throws Exception { return om.readTree(a.andReturn().getResponse().getContentAsString()); }

    private ResultActions call(String t, String url, String json) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions getAs(String t, String url) throws Exception {
        return mvc.perform(get(url).header("Authorization", "Bearer " + t));
    }

    private String login(String email) throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\",\"nickname\":\"준호\"}"));
        return body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"}"))).at("/data/accessToken").asText();
    }

    private void analyzedSession(String t, long scene, long pet, String key) throws Exception {
        long sid = body(call(t, "/api/v1/sessions", "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\"}")).at("/data/sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = body(call(t, base, "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}")).at("/data/uploadId").asText();
        call(t, base + "/complete", "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}").andExpect(status().isOk());
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON)
            .content("{\"idempotencyKey\":\"" + key + "\",\"modelVersion\":\"v1\",\"durationSec\":1800,"
                + "\"tracks\":[{\"trackId\":1,\"distance\":5,\"turns\":5}],"
                + "\"events\":[{\"trackId\":1,\"type\":\"STATE\",\"label\":\"LYING\",\"startSec\":0,\"endSec\":1800,\"zone\":\"러그\"}],"
                + "\"placeStats\":[{\"trackId\":1,\"zone\":\"러그\",\"seconds\":1800}]}")).andExpect(status().isOk());
    }

    @Test
    void createReportShareViewRevokeAndExpire() throws Exception {
        String t = login("s1@example.com");
        String other = login("s2@example.com");
        long scene = body(call(t, "/api/v1/scenes", "{\"name\":\"거실\"}")).at("/data/sceneId").asLong();
        long pet = body(call(t, "/api/v1/pets", "{\"name\":\"보리\",\"species\":\"DOG\"}")).at("/data/petId").asLong();
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Seoul")); // startedAt 기본값과 같은 기준
        String range = "{\"fromDate\":\"" + today.minusDays(7) + "\",\"toDate\":\"" + today + "\"}";

        call(t, "/api/v1/pets/" + pet + "/reports", range).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("NO_ANALYZED_SESSION"));
        analyzedSession(t, scene, pet, "s-a1");
        call(t, "/api/v1/pets/" + pet + "/reports", "{\"fromDate\":\"" + today.minusDays(200) + "\",\"toDate\":\"" + today + "\"}")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_RANGE"));
        long reportId = body(call(t, "/api/v1/pets/" + pet + "/reports", range).andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.sessionCount").value(1))).at("/data/reportId").asLong();
        getAs(t, "/api/v1/pets/" + pet + "/reports").andExpect(jsonPath("$.data.items.length()").value(1));
        getAs(other, "/api/v1/reports/" + reportId).andExpect(status().isNotFound());

        // 링크 발급: 원문 토큰은 응답에만 있고 DB에는 해시만 있다
        call(t, "/api/v1/reports/" + reportId + "/share-links", "{\"expiresInDays\":0,\"scope\":\"SUMMARY\"}").andExpect(status().isBadRequest());
        JsonNode link = body(call(t, "/api/v1/reports/" + reportId + "/share-links", "{\"expiresInDays\":7,\"scope\":\"SUMMARY\"}")
            .andExpect(status().isCreated()));
        String url = link.at("/data/url").asText();
        String token = url.substring(url.lastIndexOf('/') + 1);
        long linkId = link.at("/data/linkId").asLong();
        Assertions.assertEquals(0, jdbc.queryForObject("select count(*) from share_links where token_hash = ?", Integer.class, token));
        Assertions.assertEquals(64, jdbc.queryForObject("select length(token_hash) from share_links where id = ?", Integer.class, linkId));

        // 로그인 없이 열람, 가구·사용자 정보는 없다
        JsonNode view = body(mvc.perform(get("/api/v1/share/" + token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.pet.name").value("보리")).andExpect(jsonPath("$.data.disclaimer").exists()));
        Assertions.assertFalse(view.toString().contains("householdId"));
        mvc.perform(get("/api/v1/share/" + token)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/share/not-a-token")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("LINK_NOT_FOUND"));
        getAs(t, "/api/v1/reports/" + reportId + "/share-links").andExpect(jsonPath("$.data[0].accessCount").value(2));

        // 다른 가구는 폐기할 수 없고, 소유자는 폐기하면 즉시 접근 불가
        mvc.perform(delete("/api/v1/share-links/" + linkId).header("Authorization", "Bearer " + other)).andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/share-links/" + linkId).header("Authorization", "Bearer " + t)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/share/" + token)).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("LINK_REVOKED"));

        // 만료
        JsonNode link2 = body(call(t, "/api/v1/reports/" + reportId + "/share-links", "{\"expiresInDays\":1,\"scope\":\"SUMMARY_WITH_CLIPS\"}"));
        String token2 = link2.at("/data/url").asText();
        token2 = token2.substring(token2.lastIndexOf('/') + 1);
        jdbc.update("update share_links set expires_at = ? where id = ?", java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusMinutes(1), link2.at("/data/linkId").asLong());
        mvc.perform(get("/api/v1/share/" + token2)).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("LINK_EXPIRED"));
    }
}
