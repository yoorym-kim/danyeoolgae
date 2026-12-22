package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** M002 로그인 시도 제한과 리프레시 토큰 도용 감지. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:authsecurity;MODE=PostgreSQL")
class AuthSecurityTest {
    private static final String RIGHT = "Aa1!" + UUID.randomUUID();
    private static final String WRONG = "Bb2!" + UUID.randomUUID();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;
    @SpyBean Clock clock;

    @AfterEach
    void realClock() { org.mockito.Mockito.reset(clock); }

    private JsonNode call(int status, MockHttpServletRequestBuilder req, Map<String, String> json) throws Exception {
        MockHttpServletResponse res = mvc.perform(req.contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsString(json))).andReturn().getResponse();
        assertEquals(status, res.getStatus(), res.getContentAsString(StandardCharsets.UTF_8));
        return om.readTree(res.getContentAsString(StandardCharsets.UTF_8));
    }

    private String signup() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        call(201, post("/api/v1/auth/signup"), Map.of("email", email, "password", RIGHT));
        return email;
    }

    private JsonNode login(int status, String email, String password) throws Exception {
        return call(status, post("/api/v1/auth/login"), Map.of("email", email, "password", password));
    }

    private JsonNode refresh(int status, String token) throws Exception {
        return call(status, post("/api/v1/auth/refresh"), Map.of("refreshToken", token)).path("data");
    }

    private String loginToken(String email) throws Exception { return login(200, email, RIGHT).at("/data/refreshToken").asText(); }

    @Test
    void 다섯_번_틀리면_맞는_비밀번호도_10분_동안_거절한다() throws Exception {
        String email = signup();
        for (int i = 0; i < 5; i++) assertEquals("INVALID_CREDENTIALS", login(401, email, WRONG).path("code").asText());
        assertEquals("TOO_MANY_ATTEMPTS", login(429, email, RIGHT).path("code").asText());
        login(429, email.toUpperCase(), RIGHT); // 대소문자를 바꿔도 같은 이메일로 센다

        Instant later = Instant.now().plus(Duration.ofMinutes(11));
        org.mockito.Mockito.doReturn(later).when(clock).instant();
        login(200, email, RIGHT);
    }

    @Test
    void 로그인하면_틀린_횟수를_처음부터_센다() throws Exception {
        String email = signup();
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 4; i++) login(401, email, WRONG);
            login(200, email, RIGHT);
        }
    }

    @Test
    void 없는_이메일도_가입된_이메일과_똑같이_답한다() throws Exception {
        String known = signup();
        String unknown = UUID.randomUUID() + "@example.com";
        for (int i = 0; i < 5; i++) assertEquals(login(401, known, WRONG), login(401, unknown, WRONG));
        assertEquals(login(429, known, WRONG), login(429, unknown, WRONG));
    }

    @Test
    void 탈퇴할_때_비밀번호_대입도_막는다() throws Exception {
        String access = login(200, signup(), RIGHT).at("/data/accessToken").asText();
        for (int i = 0; i < 5; i++) call(400, delete("/api/v1/users/me").header("Authorization", "Bearer " + access), Map.of("password", WRONG));
        call(429, delete("/api/v1/users/me").header("Authorization", "Bearer " + access), Map.of("password", RIGHT));
    }

    @Test
    void 이미_바꾼_토큰이_다시_오면_그_계정의_모든_기기를_로그아웃한다() throws Exception {
        String email = signup();
        String stolen = loginToken(email);
        String otherDevice = loginToken(email);
        String someoneElse = loginToken(signup());
        String current = refresh(200, stolen).path("refreshToken").asText();
        jdbc.update("update refresh_tokens set revoked_at = dateadd('SECOND', -60, revoked_at) where revoked_at is not null");

        refresh(401, stolen);
        refresh(401, current);
        refresh(401, otherDevice);
        refresh(200, someoneElse);
        login(200, email, RIGHT);
    }

    @Test
    void 바로_다시_보낸_요청은_거절만_하고_로그아웃하지_않는다() throws Exception {
        String old = loginToken(signup());
        String current = refresh(200, old).path("refreshToken").asText();
        refresh(401, old);
        assertNotEquals("", refresh(200, current).path("refreshToken").asText());
    }

    @Test
    void 같은_토큰을_동시에_보내면_한_번만_바꿔_준다() throws Exception {
        String token = loginToken(signup());
        Callable<Integer> send = () -> mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
            .content(om.writeValueAsString(Map.of("refreshToken", token)))).andReturn().getResponse().getStatus();
        try (var pool = Executors.newFixedThreadPool(8)) {
            var statuses = pool.invokeAll(Stream.generate(() -> send).limit(8).toList()).stream().map(f -> {
                try { return f.get(); } catch (Exception e) { throw new IllegalStateException(e); }
            }).sorted().toList();
            assertEquals(java.util.List.of(200, 401, 401, 401, 401, 401, 401, 401), statuses);
        }
    }

    @Test
    void 로그아웃한_토큰을_다시_보내도_다른_기기는_유지된다() throws Exception {
        String email = signup();
        String phone = loginToken(email);
        String pc = loginToken(email);
        call(200, post("/api/v1/auth/logout"), Map.of("refreshToken", phone));
        refresh(401, phone);
        refresh(200, pc);
    }
}
