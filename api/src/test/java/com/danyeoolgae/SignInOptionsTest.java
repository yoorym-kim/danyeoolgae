package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessagePreparator;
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

    /** 코드 "u숫자"는 그 회원번호로(뒤에 ":이메일"을 붙이면 확인된 이메일, ":!이메일"은 확인되지 않은 이메일과 함께), "down"은 500으로, 나머지는 만료된 코드로 답한다. */
    private static HttpServer kakao() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/", x -> {
                String body = URLDecoder.decode(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), StandardCharsets.UTF_8);
                int status = 200;
                String json;
                if (x.getRequestURI().getPath().equals("/v2/user/me")) {
                    String[] who = x.getRequestHeaders().getFirst("Authorization").replace("Bearer t", "").split(":", 2);
                    json = "{\"id\":" + who[0] + ",\"connected_at\":\"2026-01-01T00:00:00Z\"" + (who.length == 1 ? "}"
                        : ",\"kakao_account\":{\"email\":\"" + who[1].replace("!", "") + "\",\"is_email_valid\":true,\"is_email_verified\":" + !who[1].startsWith("!") + "}}");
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
    @SpyBean Clock clock;

    @AfterEach
    void realClock() { reset(clock); }

    private void later(Duration d) { doReturn(Instant.now().plus(d)).when(clock).instant(); }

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

    private MimeMessage sentMail() throws Exception {
        ArgumentCaptor<MimeMessagePreparator> m = ArgumentCaptor.forClass(MimeMessagePreparator.class);
        verify(mail, atLeastOnce()).send(m.capture());
        MimeMessage message = new MimeMessage((Session) null);
        m.getValue().prepare(message);
        message.saveChanges();
        return message;
    }

    private String sentCode() throws Exception { return sentMail().getSubject().replaceAll("\\D", ""); }

    private Reply verifyCode(String email, String code) throws Exception {
        return call(post("/api/v1/auth/email-code/verify"), null, "{\"email\":\"" + email + "\",\"code\":\"" + code + "\"}");
    }

    private Reply kakaoSignup(String signupToken, boolean agreed) throws Exception {
        return call(post("/api/v1/auth/kakao/signup"), null, "{\"signupToken\":\"" + signupToken + "\",\"termsAgreed\":" + agreed + "}");
    }

    /** 처음 온 카카오 계정을 약관 동의까지 마쳐 가입시키고 액세스 토큰을 돌려준다. */
    private String joinKakao(String code) throws Exception {
        return kakaoSignup(kakaoLogin(code).json.at("/data/signupToken").asText(), true).json.at("/data/accessToken").asText();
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

        doThrow(new MailSendException("down")).when(mail).send(any(MimeMessagePreparator.class));
        assertEquals("MAIL_FAILED", askCode("mail3@example.com").code());
        doNothing().when(mail).send(any(MimeMessagePreparator.class));
        assertEquals(200, askCode("mail3@example.com").status); // 못 보냈으면 바로 다시 받을 수 있다
    }

    @Test
    void M002_kakaoCreatesAnAccountOnceAndWithdrawsWithoutPassword() throws Exception {
        JsonNode option = call(get("/api/v1/auth/options"), null, null).json.path("data");
        assertEquals("{\"emailVerification\":true,\"kakao\":{\"clientId\":\"test-id\",\"redirectUri\":\"http://localhost:5173/login/kakao\"}}", option.toString());

        JsonNode first = kakaoLogin("u9001").json.path("data");
        assertTrue(first.path("accessToken").isNull()); // 약관에 동의하기 전에는 로그인되지 않는다
        String signupToken = first.path("signupToken").asText();
        assertEquals(401, call(get("/api/v1/users/me"), signupToken, null).status);
        assertEquals(400, kakaoSignup(signupToken, false).status);
        String token = kakaoSignup(signupToken, true).json.at("/data/accessToken").asText();
        assertEquals("KAKAO_SIGNUP_EXPIRED", kakaoSignup(token, true).code()); // 액세스 토큰으로는 가입할 수 없다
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
    void M001_verifiedCodeStaysForSignupAndResendReplacesIt() throws Exception {
        String email = "mail4@example.com";
        JsonNode sent = askCode(email).json.path("data");
        assertEquals("{\"expiresIn\":600,\"resendAfter\":60}", sent.toString());
        String first = sentCode();
        assertEquals("EMAIL_CODE_INVALID", verifyCode(email, first.equals("000000") ? "111111" : "000000").code());
        assertEquals(1800, verifyCode(email, first).json.at("/data/expiresIn").asLong());

        later(Duration.ofSeconds(61)); // 다시 받으면 인증까지 마친 앞 코드도 쓸 수 없다
        assertEquals(200, askCode(email).status);
        String second = sentCode();
        if (!first.equals(second)) assertEquals("EMAIL_CODE_INVALID", signup(email, first).code());

        assertEquals(200, verifyCode(" Mail4@Example.com".strip(), second).status);
        later(Duration.ofMinutes(20)); // 처음 10분은 지났지만 인증하고 30분 안이다
        assertEquals(201, signup("Mail4@Example.com", second).status);
        assertEquals("EMAIL_CODE_EXPIRED", verifyCode(email, second).code()); // 가입에 쓴 코드는 사라진다
        assertEquals("EMAIL_DUPLICATED", signup(email, second).code()); // 대소문자만 다른 이메일도 같은 이메일이다
    }

    @Test
    void M001_codeExpiresAfterTenMinutesAndVerifiedOneAfterThirty() throws Exception {
        String email = "mail5@example.com";
        askCode(email);
        String code = sentCode();
        later(Duration.ofMinutes(10).plusSeconds(1));
        assertEquals("EMAIL_CODE_EXPIRED", verifyCode(email, code).code());
        assertEquals("EMAIL_CODE_EXPIRED", signup(email, code).code());

        assertEquals(200, askCode(email).status);
        code = sentCode();
        assertEquals(200, verifyCode(email, code).status);
        later(Duration.ofMinutes(41));
        assertEquals("EMAIL_CODE_EXPIRED", signup(email, code).code());
    }

    @Test
    void M001_wrongCodesAreCountedAcrossVerifyAndSignup() throws Exception {
        String email = "mail6@example.com";
        askCode(email);
        for (int i = 0; i < 3; i++) assertEquals("EMAIL_CODE_INVALID", verifyCode(email, "x").code());
        for (int i = 0; i < 2; i++) assertEquals("EMAIL_CODE_INVALID", signup(email, "x").code());
        assertEquals("EMAIL_CODE_EXPIRED", verifyCode(email, sentCode()).code());
    }

    @Test
    void M001_mailHasPlainTextAndHtml() throws Exception {
        askCode("mail7@example.com");
        MimeMessage m = sentMail();
        String code = sentCode();
        assertEquals("[다녀올개!] 이메일 인증코드 " + code, m.getSubject());
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        m.writeTo(raw);
        assertTrue(raw.toString(StandardCharsets.UTF_8).contains("text/plain"));
        assertTrue(raw.toString(StandardCharsets.UTF_8).contains("text/html"));
    }

    @Test
    void M002_oneEmailHasOneAccount() throws Exception {
        String token = joinKakao("u9101:Shared@Example.com");
        clearInvocations(mail);
        Reply blocked = askCode("shared@example.com");
        assertEquals("EMAIL_DUPLICATED", blocked.code());
        assertTrue(blocked.json.path("message").asText().contains("카카오"));
        verifyNoInteractions(mail); // 인증코드를 보내지 않는다
        assertEquals("EMAIL_DUPLICATED", signup("shared@example.com", "123456").code());
        assertEquals("INVALID_CREDENTIALS", call(post("/api/v1/auth/login"), null, "{\"email\":\"shared@example.com\",\"password\":\"Passw0rd!\"}").code());
        assertFalse(call(get("/api/v1/users/me"), token, null).json.at("/data/hasPassword").asBoolean());

        askCode("own@example.com"); // 반대로 이메일로 먼저 가입했으면 카카오 계정을 만들지 않는다
        assertEquals(201, signup("own@example.com", sentCode()).status);
        assertEquals("EMAIL_DUPLICATED", kakaoLogin("u9102:own@example.com").code());
        assertFalse(kakaoLogin("u9102:!own@example.com").json.at("/data/signupToken").isNull()); // 확인되지 않은 이메일은 쓰지 않는다
    }

    @Test
    void M002_emailIsFilledInOnTheNextLogin() throws Exception {
        joinKakao("u9201");
        assertEquals(200, askCode("late@example.com").status);
        assertFalse(kakaoLogin("u9201:late@example.com").json.at("/data/accessToken").isNull());
        later(Duration.ofSeconds(61));
        assertEquals("EMAIL_DUPLICATED", askCode("late@example.com").code());
    }

    @Test
    void M002_kakaoFailuresAreExplained() throws Exception {
        assertEquals("KAKAO_CODE_INVALID", kakaoLogin("expired").code());
        assertEquals("KAKAO_UNAVAILABLE", kakaoLogin("down").code());
    }

    private Reply changePassword(String token, String password, String code) throws Exception {
        return call(put("/api/v1/users/me/password"), token, "{\"password\":\"" + password + "\",\"emailCode\":\"" + code + "\"}");
    }

    private Reply login(String email, String password) throws Exception {
        return call(post("/api/v1/auth/login"), null, "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
    }

    @Test
    void M001_passwordChangesWithAMailedCodeAndLogsOutOtherDevices() throws Exception {
        String email = "pw1@example.com", codeUrl = "/api/v1/users/me/password/email-code";
        askCode(email);
        String signupCode = sentCode();
        assertEquals(201, signup(email, signupCode).status);
        JsonNode phone = login(email, "Passw0rd!").json.path("data"), laptop = login(email, "Passw0rd!").json.path("data");
        String token = phone.path("accessToken").asText();
        JsonNode me = call(get("/api/v1/users/me"), token, null).json.path("data");
        assertEquals(email, me.path("email").asText());
        assertEquals("EMAIL", me.path("loginType").asText());

        assertEquals(401, call(post(codeUrl), null, null).status);
        assertEquals("EMAIL_CODE_EXPIRED", changePassword(token, "Newpass1!", signupCode).code()); // 코드를 받은 적이 없다
        assertEquals(200, call(post(codeUrl), token, null).status);
        MimeMessage m = sentMail();
        assertEquals(email, m.getAllRecipients()[0].toString());
        String code = sentCode();
        assertEquals("EMAIL_CODE_INVALID", call(post(codeUrl + "/verify"), token, "{\"code\":\"x\"}").code());
        assertEquals(1800, call(post(codeUrl + "/verify"), token, "{\"code\":\"" + code + "\"}").json.at("/data/expiresIn").asLong());
        assertEquals(400, changePassword(token, "short", code).status);
        assertEquals(200, login(email, "Passw0rd!").status); // 아직 그대로다

        JsonNode renewed = changePassword(token, "Newpass1!", code).json.path("data");
        assertEquals("INVALID_CREDENTIALS", login(email, "Passw0rd!").code());
        assertEquals(200, login(email, "Newpass1!").status);
        assertEquals(401, call(post("/api/v1/auth/refresh"), null, "{\"refreshToken\":\"" + laptop.path("refreshToken").asText() + "\"}").status);
        assertEquals(200, call(post("/api/v1/auth/refresh"), null, "{\"refreshToken\":\"" + renewed.path("refreshToken").asText() + "\"}").status);
        assertEquals("EMAIL_CODE_EXPIRED", changePassword(token, "Another1!", code).code()); // 한 번만 쓴다
    }

    @Test
    void M001_signupAndPasswordCodesAreNotInterchangeable() throws Exception {
        askCode("pw2@example.com");
        assertEquals(201, signup("pw2@example.com", sentCode()).status);
        String token = login("pw2@example.com", "Passw0rd!").json.at("/data/accessToken").asText();
        call(post("/api/v1/users/me/password/email-code"), token, null);
        assertEquals("EMAIL_CODE_EXPIRED", verifyCode("pw2@example.com", sentCode()).code());
    }

    @Test
    void M001_kakaoAccountHasNoPasswordToChange() throws Exception {
        String token = joinKakao("u9301:kakao1@example.com");
        JsonNode me = call(get("/api/v1/users/me"), token, null).json.path("data");
        assertEquals("KAKAO", me.path("loginType").asText());
        assertEquals("kakao1@example.com", me.path("email").asText());
        clearInvocations(mail);
        assertEquals("NO_PASSWORD", call(post("/api/v1/users/me/password/email-code"), token, null).code());
        assertEquals("NO_PASSWORD", changePassword(token, "Newpass1!", "123456").code());
        verifyNoInteractions(mail);
        assertTrue(call(get("/api/v1/users/me"), joinKakao("u9302"), null).json.at("/data/email").isNull());
    }
}
