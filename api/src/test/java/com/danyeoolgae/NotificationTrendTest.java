package com.danyeoolgae;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.danyeoolgae.infra.storage.FakeVideoStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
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
class NotificationTrendTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;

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

    private long session(String t, long scene, long pet) throws Exception {
        long sid = body(call(t, "/api/v1/sessions", "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\"}")).at("/data/sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = body(call(t, base, "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}")).at("/data/uploadId").asText();
        call(t, base + "/complete", "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}").andExpect(status().isOk());
        return sid;
    }

    private void worker(long sid, String key, int doorSec) throws Exception {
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

    @Test
    void N005_mutedKindsAreNotCreated() throws Exception {
        String t = login("n5@example.com"), url = "/api/v1/users/me/notification-settings";
        getAs(t, url).andExpect(jsonPath("$.data.analysis").value(true)).andExpect(jsonPath("$.data.deviation").value(true));
        long scene = body(call(t, "/api/v1/scenes", "{\"name\":\"거실\"}")).at("/data/sceneId").asLong();
        long pet = body(call(t, "/api/v1/pets", "{\"name\":\"보리\",\"species\":\"DOG\"}")).at("/data/petId").asLong();
        set(t, "{\"analysis\":false,\"deviation\":true}").andExpect(status().isOk());
        for (int i = 0; i < 3; i++) worker(session(t, scene, pet), "n5-" + i, 120);
        getAs(t, "/api/v1/users/me/notifications").andExpect(jsonPath("$.data.totalElements").value(0));
        worker(session(t, scene, pet), "n5-far", 1700); // 분석 완료는 껐고 이탈 알림만 온다
        getAs(t, "/api/v1/users/me/notifications").andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.items[0].type").value("BASELINE_DEVIATION"));

        set(t, "{\"analysis\":true}").andExpect(status().isBadRequest()); // 빠진 값을 끔으로 받지 않는다
        getAs(t, url).andExpect(jsonPath("$.data.analysis").value(false)).andExpect(jsonPath("$.data.deviation").value(true));
        String other = login("n6@example.com");
        getAs(other, url).andExpect(jsonPath("$.data.analysis").value(true));
    }

    private ResultActions set(String t, String json) throws Exception {
        return mvc.perform(put("/api/v1/users/me/notification-settings").header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void notificationsDeviationCooldownReadAndTrend() throws Exception {
        String t = login("n1@example.com");
        String other = login("n2@example.com");
        long scene = body(call(t, "/api/v1/scenes", "{\"name\":\"거실\"}")).at("/data/sceneId").asLong();
        long pet = body(call(t, "/api/v1/pets", "{\"name\":\"보리\",\"species\":\"DOG\"}")).at("/data/petId").asLong();

        long s1 = session(t, scene, pet); worker(s1, "n-a1", 120);
        getAs(t, "/api/v1/users/me/notifications?type=ANALYSIS_DONE").andExpect(jsonPath("$.data.totalElements").value(1));
        long s2 = session(t, scene, pet); worker(s2, "n-a2", 120);
        long s3 = session(t, scene, pet); worker(s3, "n-a3", 130);
        // 학습 기간(첫 3회)에는 이탈 알림이 없다
        getAs(t, "/api/v1/pets/" + pet + "/alerts").andExpect(jsonPath("$.data.totalElements").value(0));

        long s4 = session(t, scene, pet); worker(s4, "n-a4", 900); // 평소보다 현관 체류가 크게 늘어난 날
        JsonNode alerts = body(getAs(t, "/api/v1/pets/" + pet + "/alerts").andExpect(jsonPath("$.data.totalElements").value(1)));
        org.junit.jupiter.api.Assertions.assertEquals("BASELINE_DEVIATION", alerts.at("/data/items/0/reason").asText());
        org.junit.jupiter.api.Assertions.assertTrue(alerts.at("/data/items/0/zScore").asDouble() >= 2.0);

        long s5 = session(t, scene, pet); worker(s5, "n-a5", 1000); // 쿨다운 안이라 다시 알리지 않는다
        getAs(t, "/api/v1/pets/" + pet + "/alerts").andExpect(jsonPath("$.data.totalElements").value(1));
        getAs(t, "/api/v1/users/me/notifications?type=ANALYSIS_DONE").andExpect(jsonPath("$.data.totalElements").value(5));

        // 읽음 처리, 다른 가구는 접근 불가
        long nid = body(getAs(t, "/api/v1/users/me/notifications?type=BASELINE_DEVIATION&status=UNREAD")).at("/data/items/0/notificationId").asLong();
        mvc.perform(put("/api/v1/users/me/notifications/" + nid + "/read").header("Authorization", "Bearer " + other)).andExpect(status().isNotFound());
        mvc.perform(put("/api/v1/users/me/notifications/" + nid + "/read").header("Authorization", "Bearer " + t)).andExpect(status().isOk());
        getAs(t, "/api/v1/users/me/notifications?type=BASELINE_DEVIATION&status=UNREAD").andExpect(jsonPath("$.data.totalElements").value(0));
        getAs(other, "/api/v1/pets/" + pet + "/alerts").andExpect(status().isNotFound());

        // 추세: 모두 오늘 시작이라 이번 주 한 구간에 5회
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Seoul")); // startedAt 기본값과 같은 기준
        getAs(t, "/api/v1/pets/" + pet + "/progress?from=" + today.minusDays(7) + "&to=" + today.plusDays(1))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.points.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
            .andExpect(jsonPath("$.data.points[0].avgAnxietyIndex").exists());
        JsonNode day = body(getAs(t, "/api/v1/pets/" + pet + "/progress?unit=DAY&from=" + today + "&to=" + today));
        org.junit.jupiter.api.Assertions.assertEquals(5, day.at("/data/points/0/sessions").asInt());
        getAs(t, "/api/v1/pets/" + pet + "/progress?from=" + today + "&to=" + today.minusDays(1)).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_RANGE"));
    }

    @Test
    void failureNotificationOnThirdAttempt() throws Exception {
        String t = login("n3@example.com");
        long scene = body(call(t, "/api/v1/scenes", "{\"name\":\"거실\"}")).at("/data/sceneId").asLong();
        long pet = body(call(t, "/api/v1/pets", "{\"name\":\"콩이\",\"species\":\"DOG\"}")).at("/data/petId").asLong();
        long sid = session(t, scene, pet);
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        mvc.perform(post(api + "/analysis-failure").header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON)
            .content("{\"reason\":\"oom\",\"attempt\":1}"));
        getAs(t, "/api/v1/users/me/notifications?type=ANALYSIS_FAILED").andExpect(jsonPath("$.data.totalElements").value(0));
        mvc.perform(post(api + "/analysis-failure").header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON)
            .content("{\"reason\":\"oom\",\"attempt\":3}"));
        getAs(t, "/api/v1/users/me/notifications?type=ANALYSIS_FAILED").andExpect(jsonPath("$.data.totalElements").value(1));
    }
}
