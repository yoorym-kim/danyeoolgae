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

        long done = notifications.save(new Notification(user, household, "ANALYSIS_DONE", null, pet, null, null)).getId();
        long failed = notifications.save(new Notification(user, household, "ANALYSIS_FAILED", null, null, null, null)).getId();
        long deviation = notifications.save(new Notification(user, household, "BASELINE_DEVIATION", null, pet, "pacingScore", 2.5)).getId();

        assertEquals(expected("{\"items\":["
            + item(deviation, "BASELINE_DEVIATION") + "," + item(failed, "ANALYSIS_FAILED") + "," + item(done, "ANALYSIS_DONE")
            + "],\"page\":0,\"totalElements\":3}"), maskCreatedAt(send(get("/api/v1/users/me/notifications"), null)));
        assertEquals(expected("{\"items\":[{\"alertId\":" + deviation + ",\"reason\":\"BASELINE_DEVIATION\",\"metric\":\"pacingScore\","
                + "\"zScore\":2.5,\"sessionId\":null,\"createdAt\":\"T\"}],\"page\":0,\"totalElements\":1}"),
            maskCreatedAt(send(get("/api/v1/pets/" + pet + "/alerts"), null)));
    }

    private String item(long id, String type) {
        return "{\"notificationId\":" + id + ",\"type\":\"" + type + "\",\"sessionId\":null,\"createdAt\":\"T\",\"read\":false}";
    }
}
