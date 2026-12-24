package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.entity.Notification;
import com.danyeoolgae.repository.HouseholdMemberRepository;
import com.danyeoolgae.repository.NotificationRepository;
import com.danyeoolgae.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 알림 목록(N008)과 이탈 알림(N001) 응답 JSON 전체를 고정한다. createdAt 값만 자리표시자로 바꿔 비교한다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NotificationContractTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired NotificationRepository notifications;
    @Autowired UserRepository users;
    @Autowired HouseholdMemberRepository members;

    private String token;

    private JsonNode send(MockHttpServletRequestBuilder req, String json) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return om.readTree(mvc.perform(req).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private JsonNode maskCreatedAt(JsonNode response) {
        for (JsonNode item : response.at("/data/items")) {
            assertTrue(item.path("createdAt").asText().matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d.*"), item.toString());
            ((ObjectNode) item).put("createdAt", "T");
        }
        return response;
    }

    private JsonNode expected(String data) throws Exception {
        return om.readTree("{\"code\":\"SUCCESS\",\"message\":\"성공\",\"data\":" + data + "}");
    }

    @Test
    void N008_N001_notificationJsonIsFixed() throws Exception {
        String email = "nc1@example.com";
        String login = "{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"";
        send(post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        token = send(post("/api/v1/auth/login"), login + "}").at("/data/accessToken").asText();
        long pet = send(post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").at("/data/petId").asLong();
        long user = users.findAll().stream().filter(u -> u.getEmail().equals(email)).findFirst().orElseThrow().getId();
        long household = members.findByUserId(user).orElseThrow().getHouseholdId();

        var at = java.time.LocalDateTime.of(2026, 3, 3, 10, 0);
        long done = notifications.save(new Notification(user, household, "ANALYSIS_DONE", null, pet, null, null, at)).getId();
        long failed = notifications.save(new Notification(user, household, "ANALYSIS_FAILED", null, null, null, null, at)).getId();
        long deviation = notifications.save(new Notification(user, household, "BASELINE_DEVIATION", null, pet, "pacingScore", 2.5, at)).getId();

        assertEquals(expected("{\"items\":["
            + item(deviation, "BASELINE_DEVIATION", pet, "\"pacingScore\"") + "," + item(failed, "ANALYSIS_FAILED", null, "null") + "," + item(done, "ANALYSIS_DONE", pet, "null")
            + "],\"page\":0,\"totalElements\":3}"), maskCreatedAt(send(get("/api/v1/users/me/notifications"), null)));
        assertEquals(expected("{\"items\":[{\"alertId\":" + deviation + ",\"reason\":\"BASELINE_DEVIATION\",\"metric\":\"pacingScore\","
                + "\"zScore\":2.5,\"sessionId\":null,\"createdAt\":\"T\"}],\"page\":0,\"totalElements\":1}"),
            maskCreatedAt(send(get("/api/v1/pets/" + pet + "/alerts"), null)));
    }

    /** 여러 마리 세션은 누구 것인지 정할 수 없으므로 완료·실패 알림의 petId가 null이다. */
    @Test
    void N008_analysisNotificationPetIdIsNullForMultiPetSession() throws Exception {
        String login = "{\"email\":\"nc2@example.com\",\"password\":\"Passw0rd!\"";
        send(post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        token = send(post("/api/v1/auth/login"), login + "}").at("/data/accessToken").asText();
        long scene = send(post("/api/v1/scenes"), "{\"name\":\"거실\"}").at("/data/sceneId").asLong();
        long a = send(post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").at("/data/petId").asLong();
        long b = send(post("/api/v1/pets"), "{\"name\":\"콩이\",\"species\":\"DOG\"}").at("/data/petId").asLong();

        for (String pets : new String[] {a + "," + b, String.valueOf(b)}) {
            for (boolean ok : new boolean[] {true, false}) {
                long sid = send(post("/api/v1/sessions"), "{\"sceneId\":" + scene + ",\"petIds\":[" + pets + "],\"mode\":\"UPLOAD\"}")
                    .at("/data/sessionId").asLong();
                finish(sid, ok);
                JsonNode latest = send(get("/api/v1/users/me/notifications"), null).at("/data/items/0");
                assertEquals(ok ? "ANALYSIS_DONE" : "ANALYSIS_FAILED", latest.path("type").asText());
                assertEquals(sid, latest.path("sessionId").asLong());
                // 누구 것인지 정할 수 없어도 함께 나온 아이의 이름은 모두 알려 준다
                assertEquals(pets.contains(",") ? List.of("보리", "콩이") : List.of("콩이"), latest.path("pets").findValuesAsText("name"));
                assertTrue(latest.path("startedAt").asText().startsWith("20"), latest.toString());
                if (pets.contains(",")) assertTrue(latest.path("petId").isNull(), latest.toString());
                else assertEquals(b, latest.path("petId").asLong(), latest.toString());
            }
        }
    }

    private void finish(long sid, boolean ok) throws Exception {
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = send(post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").at("/data/uploadId").asText();
        send(post(base + "/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\""
            + com.danyeoolgae.infra.storage.FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}");
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        mvc.perform(post(api + (ok ? "/analysis-result" : "/analysis-failure")).header("X-Worker-Token", "test-worker-token")
            .contentType(MediaType.APPLICATION_JSON).content(ok
                ? "{\"idempotencyKey\":\"mp-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":600}"
                : "{\"reason\":\"oom\",\"attempt\":3}"));
    }

    private String item(long id, String type, Long petId, String metric) {
        return "{\"notificationId\":" + id + ",\"type\":\"" + type + "\",\"sessionId\":null,\"petId\":" + petId + ",\"createdAt\":\"T\",\"read\":false,\"date\":null,\"sessions\":null,\"pets\":["
            + (petId == null ? "" : "{\"petId\":" + petId + ",\"name\":\"보리\",\"grade\":null}") + "],\"startedAt\":null,\"durationSec\":null,\"metric\":" + metric + "}";
    }

    @Test
    void N008_N001_openApiExposesFieldsEnumsAndNullable() throws Exception {
        JsonNode schemas = send(get("/api/v1/docs"), null).at("/components/schemas");
        assertFields(schemas, "NotificationPage", "items,page,totalElements");
        assertFields(schemas, "NotificationItem", "notificationId,type,sessionId,petId,createdAt,read,date,sessions,pets,startedAt,durationSec,metric");
        assertFields(schemas, "AlertPage", "items,page,totalElements");
        assertFields(schemas, "Alert", "alertId,reason,metric,zScore,sessionId,createdAt");
        assertEquals(om.readTree("[\"ANALYSIS_DONE\",\"ANALYSIS_FAILED\",\"BASELINE_DEVIATION\",\"DAILY_DIGEST\"]"), schemas.at("/NotificationItem/properties/type/enum"));
        assertEquals(om.readTree("[\"calmDelay\",\"onsetEarliness\",\"doorZoneRatio\",\"pacingScore\"]"), schemas.at("/Alert/properties/metric/enum"));
        assertTrue(schemas.at("/NotificationItem/properties/sessionId/nullable").asBoolean());
        assertTrue(schemas.at("/NotificationItem/properties/petId/nullable").asBoolean());
    }

    /** 모든 필드가 있고 required인지 확인한다. */
    private void assertFields(JsonNode schemas, String name, String fields) {
        java.util.Set<String> expected = java.util.Set.of(fields.split(","));
        java.util.Set<String> properties = new java.util.HashSet<>();
        schemas.at("/" + name + "/properties").fieldNames().forEachRemaining(properties::add);
        assertEquals(expected, properties, name);
        java.util.Set<String> required = new java.util.HashSet<>();
        schemas.at("/" + name + "/required").forEach(n -> required.add(n.asText()));
        assertEquals(expected, required, name + " required");
    }
}
