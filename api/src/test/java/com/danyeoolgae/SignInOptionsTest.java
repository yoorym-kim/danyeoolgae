package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** M001 이메일 확인, M002 카카오 로그인을 켰을 때. 꺼진 상태는 {@link AuthOptionsOffTest}. */
@SpringBootTest(properties = {"spring.mail.host=smtp.test", "spring.mail.username=from@example.com",
    "app.kakao.client-id=test-id", "app.kakao.client-secret=test-secret"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SignInOptionsTest {
    private static final HttpServer KAKAO = kakao();
    private static final List<String> TOKEN_REQUESTS = new ArrayList<>();

    /** 코드 "u숫자"는 그 회원번호로, "down"은 500으로, 나머지는 만료된 코드로 답한다. */
    private static HttpServer kakao() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/", x -> {
                String body = URLDecoder.decode(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), StandardCharsets.UTF_8);
                int status = 200;
                String json;
                if (x.getRequestURI().getPath().equals("/v2/user/me")) {
                    json = "{\"id\":" + x.getRequestHeaders().getFirst("Authorization").replace("Bearer t", "") + ",\"connected_at\":\"2026-01-01T00:00:00Z\"}";
                } else {
                    TOKEN_REQUESTS.add(body);
                    String code = body.replaceAll(".*code=", "");
                    status = code.startsWith("u") ? 200 : code.equals("down") ? 500 : 400;
                    json = status == 200 ? "{\"token_type\":\"bearer\",\"access_token\":\"t" + code.substring(1) + "\"}" : "{\"error\":\"invalid_grant\"}";
                }
                byte[] out = json.getBytes(StandardCharsets.UTF_8);
                x.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
                x.sendResponseHeaders(status, out.length);
                x.getResponseBody().write(out);
                x.close();
            });
            s.start();
            return s;
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void urls(DynamicPropertyRegistry r) {
        String url = "http://127.0.0.1:" + KAKAO.getAddress().getPort();
        r.add("app.kakao.auth-url", () -> url);
        r.add("app.kakao.api-url", () -> url);
    }

    @AfterAll
    static void stop() { KAKAO.stop(0); }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @MockBean JavaMailSender mail;

    private record Reply(int status, JsonNode json) {
        String code() { return json.path("code").asText(); }
    }

    private Reply call(MockHttpServletRequestBuilder req, String token, String json) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        var res = mvc.perform(req).andReturn().getResponse();
        return new Reply(res.getStatus(), om.readTree(res.getContentAsString(StandardCharsets.UTF_8)));
    }

    private Reply askCode(String email) throws Exception { return call(post("/api/v1/auth/email-code"), null, "{\"email\":\"" + email + "\"}"); }

    private String sentCode() {
        ArgumentCaptor<SimpleMailMessage> m = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, atLeastOnce()).send(m.capture());
        return m.getValue().getSubject().replaceAll("\\D", "");
    }

    private Reply signup(String email, String code) throws Exception {
        return call(post("/api/v1/auth/signup"), null, "{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"" + (code == null ? "" : ",\"emailCode\":\"" + code + "\"") + "}");
    }

    private Reply kakaoLogin(String code) throws Exception { return call(post("/api/v1/auth/kakao"), null, "{\"code\":\"" + code + "\"}"); }

    @Test
    void M001_signupNeedsTheMailedCodeOnce() throws Exception {
        assertEquals("EMAIL_CODE_EXPIRED", signup("mail1@example.com", null).code()); // 코드를 받은 적이 없다
        assertEquals(200, askCode("mail1@example.com").status);
        String code = sentCode();
        assertEquals(6, code.length());
        assertEquals("EMAIL_CODE_INVALID", signup("mail1@example.com", code.equals("000000") ? "111111" : "000000").code());
        assertEquals("EMAIL_CODE_EXPIRED", signup("other@example.com", code).code()); // 다른 이메일에는 쓸 수 없다
        assertEquals(201, signup("mail1@example.com", code).status);
        assertEquals("EMAIL_DUPLICATED", askCode("mail1@example.com").code());
    }

    @Test
    void M001_wrongCodesResendsAndMailFailureAreLimited() throws Exception {
        askCode("mail2@example.com");
        String code = sentCode();
        assertEquals("TOO_MANY_ATTEMPTS", askCode("mail2@example.com").code());
        for (int i = 0; i < 5; i++) assertEquals("EMAIL_CODE_INVALID", signup("mail2@example.com", "x").code());
        assertEquals("EMAIL_CODE_EXPIRED", signup("mail2@example.com", code).code()); // 많이 틀리면 맞는 코드도 버린다

        doThrow(new MailSendException("down")).when(mail).send(any(SimpleMailMessage.class));
        assertEquals("MAIL_FAILED", askCode("mail3@example.com").code());
        doNothing().when(mail).send(any(SimpleMailMessage.class));
        assertEquals(200, askCode("mail3@example.com").status); // 못 보냈으면 바로 다시 받을 수 있다
    }

    @Test
    void M002_kakaoCreatesAnAccountOnceAndWithdrawsWithoutPassword() throws Exception {
        JsonNode option = call(get("/api/v1/auth/options"), null, null).json.path("data");
        assertEquals("{\"emailVerification\":true,\"kakao\":{\"clientId\":\"test-id\",\"redirectUri\":\"http://localhost:5173/login/kakao\"}}", option.toString());

        String token = kakaoLogin("u9001").json.at("/data/accessToken").asText();
        assertTrue(TOKEN_REQUESTS.stream().anyMatch(r -> r.contains("client_secret=test-secret") && r.contains("redirect_uri=http://localhost:5173/login/kakao")));
        JsonNode me = call(get("/api/v1/users/me"), token, null).json.path("data");
        assertTrue(me.path("nickname").isNull());
        assertFalse(me.path("hasPassword").asBoolean());
        String again = kakaoLogin("u9001").json.at("/data/accessToken").asText();
        assertEquals(me.path("userId"), call(get("/api/v1/users/me"), again, null).json.at("/data/userId"));
        assertEquals(201, call(post("/api/v1/pets"), token, "{\"name\":\"보리\",\"species\":\"DOG\"}").status); // 가구도 만들어진다

        assertEquals(200, call(delete("/api/v1/users/me"), token, "{}").status);
        assertEquals("ACCOUNT_WITHDRAWN", kakaoLogin("u9001").code());
    }

    @Test
    void M002_kakaoFailuresAreExplained() throws Exception {
        assertEquals("KAKAO_CODE_INVALID", kakaoLogin("expired").code());
        assertEquals("KAKAO_UNAVAILABLE", kakaoLogin("down").code());
    }
}
