package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.repository.HouseholdMemberRepository;
import com.danyeoolgae.repository.UserRepository;
import com.danyeoolgae.service.NotificationService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.TimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** 서버 시간대가 UTC여도 알림 시각과 쿨다운(6시간)은 한국 시각 하나를 기준으로 한다(N001, N008). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NotificationTimezoneTest {
    private static final Instant START = Instant.parse("2026-03-08T15:30:00Z"); // 한국 3월 9일 00:30
    private static volatile Instant now = START;

    @TestConfiguration
    static class MovableClock {
        @Bean
        @Primary
        Clock testClock() {
            return new Clock() {
                @Override public ZoneId getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(ZoneId zone) {
                    Clock base = this;
                    return new Clock() {
                        @Override public ZoneId getZone() { return zone; }
                        @Override public Clock withZone(ZoneId other) { return base.withZone(other); }
                        @Override public Instant instant() { return now; }
                    };
                }
                @Override public Instant instant() { return now; }
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired NotificationService service;
    @Autowired UserRepository users;
    @Autowired HouseholdMemberRepository members;

    private TimeZone original;

    @BeforeEach
    void serverRunsInUtc() {
        original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        now = START;
    }

    @AfterEach
    void restore() { TimeZone.setDefault(original); }

    private JsonNode send(String token, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, String json) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return om.readTree(mvc.perform(req).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void N001_cooldownAndCreatedAtUseKoreaTimeOnUtcServer() throws Exception {
        String email = "nt1@example.com";
        String login = "{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"";
        send(null, post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        String token = send(null, post("/api/v1/auth/login"), login + "}").at("/data/accessToken").asText();
        long pet = send(token, post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").at("/data/petId").asLong();
        long user = users.findAll().stream().filter(u -> u.getEmail().equals(email)).findFirst().orElseThrow().getId();
        long household = members.findByUserId(user).orElseThrow().getHouseholdId();

        assertTrue(service.baselineDeviation(household, null, pet, "pacingScore", 2.5));
        assertEquals("2026-03-09T00:30:00",
            send(token, get("/api/v1/users/me/notifications"), null).at("/data/items/0/createdAt").asText());

        now = START.plus(Duration.ofHours(6)).minusSeconds(60);
        assertFalse(service.baselineDeviation(household, null, pet, "pacingScore", 2.5), "6시간 전에는 다시 알리지 않는다");
        now = START.plus(Duration.ofHours(6)).plusSeconds(60);
        assertTrue(service.baselineDeviation(household, null, pet, "pacingScore", 2.5), "6시간이 지나면 다시 알린다");
    }

    @Test
    void N008_openApiSaysCreatedAtIsKoreaTime() throws Exception {
        JsonNode schemas = send(null, get("/api/v1/docs"), null).at("/components/schemas");
        for (String name : new String[] {"NotificationItem", "Alert"}) {
            String description = schemas.path(name).at("/properties/createdAt/description").asText();
            assertTrue(description.contains("한국 시각 기준, 시간대 없음"), name + ": " + description);
        }
    }
}
