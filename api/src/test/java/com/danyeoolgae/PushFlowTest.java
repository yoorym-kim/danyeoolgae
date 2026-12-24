package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.infra.storage.FakeVideoStorage;
import com.danyeoolgae.service.NotificationService;
import com.danyeoolgae.service.PushService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** N007 푸시, N003 하루 요약, N005 조용한 시간. 가짜 푸시 서버가 받은 것을 브라우저처럼 풀어 본다. 키는 RFC 8291 부록의 공개된 예시다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"spring.datasource.url=jdbc:h2:mem:push;MODE=PostgreSQL", "app.push.allow-localhost=true", "app.public-url=https://front.example",
    "app.push.public-key=" + PushFlowTest.VAPID_PUBLIC, "app.push.private-key=yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw"})
class PushFlowTest {
    static final String VAPID_PUBLIC = "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
    private static final String SETTINGS = "/api/v1/users/me/notification-settings", SUBS = "/api/v1/push-subscriptions";
    private static volatile Instant now = Instant.parse("2026-03-09T03:00:00Z");

    @TestConfiguration
    static class MovableClock {
        @Bean
        @Primary
        Clock testClock() {
            return new Clock() {
                @Override public ZoneId getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
                @Override public Instant instant() { return now; }
            };
        }
    }

    /** 브라우저 하나. */
    private record Browser(String path, KeyPair keys, byte[] auth) {
        String url() { return "http://127.0.0.1:" + server.getAddress().getPort() + path; }
        byte[] raw() { return PushFlowTest.raw((ECPublicKey) keys.getPublic()); }
        String json() { return "{\"endpoint\":\"" + url() + "\",\"p256dh\":\"" + b64(raw()) + "\",\"auth\":\"" + b64(auth) + "\"}"; }
    }
    private record Received(String path, Map<String, String> headers, byte[] body) {}
    private record Person(String token, long id, long household) {}
    private record Reply(int status, JsonNode body) {
        JsonNode data() { return body.path("data"); }
        String code() { return body.path("code").asText(); }
    }

    private static HttpServer server;
    private static final List<Received> received = Collections.synchronizedList(new ArrayList<>());
    private static volatile int status;
    private static int people;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;
    @Autowired PushService pushes;
    @Autowired NotificationService notifications;

    @BeforeAll
    static void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> {
            Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            x.getRequestHeaders().forEach((k, v) -> headers.put(k, v.get(0)));
            received.add(new Received(x.getRequestURI().getPath(), headers, x.getRequestBody().readAllBytes()));
            if (status / 100 == 3) x.getResponseHeaders().add("Location", "/elsewhere");
            x.sendResponseHeaders(status, -1);
            x.close();
        });
        server.start();
    }

    @AfterAll
    static void stop() { server.stop(0); }

    @BeforeEach
    void reset() {
        received.clear();
        status = 201;
        at("2026-03-09T12:00:00");
        for (String t : new String[] {"push_deliveries", "push_subscriptions", "notifications", "digest_runs"}) jdbc.update("delete from " + t);
    }

    private static void at(String korea) { now = LocalDateTime.parse(korea).atZone(ZoneId.of("Asia/Seoul")).toInstant(); }

    private Reply send(Person p, MockHttpServletRequestBuilder req, String json) throws Exception {
        if (p != null) req.header("Authorization", "Bearer " + p.token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        var res = mvc.perform(req).andReturn().getResponse();
        return new Reply(res.getStatus(), om.readTree(res.getContentAsString(StandardCharsets.UTF_8)));
    }

    private Person person() throws Exception {
        String email = "push" + people++ + "@example.com", login = "{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"";
        send(null, post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호" + people + "\"}");
        String token = send(null, post("/api/v1/auth/login"), login + "}").data().path("accessToken").asText();
        long id = jdbc.queryForObject("select id from users where email = ?", Long.class, email);
        return new Person(token, id, jdbc.queryForObject("select household_id from household_members where user_id = ?", Long.class, id));
    }

    private long pet(Person p) throws Exception { return send(p, post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").data().path("petId").asLong(); }

    private static Browser browser(String path) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        byte[] auth = new byte[16];
        new java.security.SecureRandom().nextBytes(auth);
        return new Browser(path, g.generateKeyPair(), auth);
    }

    private long subscribe(Person p, Browser b) throws Exception {
        Reply r = send(p, post(SUBS), b.json());
        assertEquals(201, r.status, r.body.toString());
        return r.data().path("subscriptionId").asLong();
    }

    private JsonNode last(Browser b) throws Exception { return om.readTree(open(b, received.get(received.size() - 1).body)); }
    private int count(String table) { return jdbc.queryForObject("select count(*) from " + table, Integer.class); }
    private static String b64(byte[] v) { return Base64.getUrlEncoder().withoutPadding().encodeToString(v); }

    // ---- 구독 ----

    @Test
    void N007_subscribeRebindsToWhoeverIsLoggedIn() throws Exception {
        Person a = person(), b = person();
        assertEquals("{\"publicKey\":\"" + VAPID_PUBLIC + "\"}", send(a, get(SUBS + "/key"), null).data().toString());
        assertEquals(401, send(null, get(SUBS + "/key"), null).status);
        Browser phone = browser("/phone");
        long id = subscribe(a, phone);
        assertEquals(id, subscribe(a, phone));
        notifications.analysisFinished(a.household, null, null, true);
        status = 500;
        pushes.dispatch(); // 앞 사람의 알림이 다시 보내기를 기다린다
        assertEquals(1, count("push_deliveries"));

        assertEquals(id, subscribe(b, phone));
        assertEquals(0, count("push_deliveries"));
        assertEquals(404, send(a, delete(SUBS + "/" + id), null).status);
        assertEquals(200, send(b, delete(SUBS + "/" + id), null).status);
        assertEquals("NOT_FOUND", send(b, delete(SUBS + "/" + id), null).code());

        Browser other = browser("/x");
        for (String bad : new String[] {"{}", other.json().replace(other.url(), "https://evil.example/x"), other.json().replace(b64(other.auth), "abc"),
            other.json().replace(b64(other.raw()), b64(new byte[65]))}) {
            Reply r = send(a, post(SUBS), bad);
            assertEquals(400, r.status, bad);
            assertEquals("INVALID_TOKEN", r.code());
        }
        for (int i = 0; i < 12; i++) subscribe(a, browser("/many" + i));
        assertEquals(List.of("/many2"), jdbc.queryForList("select endpoint from push_subscriptions order by id limit 1", String.class).stream().map(e -> e.substring(e.lastIndexOf('/'))).toList());
        assertEquals(10, count("push_subscriptions"));
    }

    // ---- 발송 ----

    @Test
    void N007_sendsEncryptedMessageOnce() throws Exception {
        Person p = person();
        long pet = pet(p);
        Browser phone = browser("/phone"), laptop = browser("/laptop");
        subscribe(p, phone);
        subscribe(p, laptop);
        notifications.analysisFinished(p.household, null, pet, true);
        pushes.dispatch();
        pushes.dispatch();
        assertEquals(2, received.size());
        assertEquals(0, count("push_deliveries"));

        Received r = received.stream().filter(x -> x.path.equals("/phone")).findFirst().orElseThrow();
        assertEquals("aes128gcm", r.headers.get("Content-Encoding"));
        assertEquals("86400", r.headers.get("TTL"));
        JsonNode m = om.readTree(open(phone, r.body));
        assertEquals("분석이 끝났어요", m.path("title").asText());
        assertEquals("보리의 외출 기록을 확인해 보세요.", m.path("body").asText());
        assertEquals("/sessions", m.path("url").asText());
        assertEquals(List.of("title", "body", "url", "tag"), names(m));
        assertThrows(Exception.class, () -> open(laptop, r.body)); // 다른 브라우저는 풀 수 없다

        String auth = r.headers.get("Authorization");
        assertTrue(auth.endsWith(", k=" + VAPID_PUBLIC));
        String jwt = auth.substring("vapid t=".length(), auth.indexOf(", k="));
        var claims = Jwts.parser().verifyWith(key(Base64.getUrlDecoder().decode(VAPID_PUBLIC))).clock(() -> Date.from(now)).build().parseSignedClaims(jwt);
        assertEquals("ES256", claims.getHeader().getAlgorithm());
        JsonNode body = om.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
        assertEquals("http://127.0.0.1:" + server.getAddress().getPort(), body.path("aud").asText()); // 배열이 아닌 문자열
        assertEquals("https://front.example", body.path("sub").asText());
        assertEquals(now.getEpochSecond() + 12 * 3600, body.path("exp").asLong());
    }

    @Test
    void N007_opensTheSessionAndSkipsWhatWasAlreadyRead() throws Exception {
        Person p = person();
        Browser phone = browser("/phone");
        subscribe(p, phone);
        long sid = analyzed(p, pet(p));
        pushes.dispatch();
        assertEquals("/sessions/" + sid, last(phone).path("url").asText());
        // 어느 외출인지 알 수 있게 아이 이름과 시작 시각을 적는다. 누구 것인지 정할 수 없으면 함께 나온 아이를 모두 적는다
        jdbc.update("update sessions set started_at = '2026-03-08 14:05:00' where id = ?", sid);
        long other = send(p, post("/api/v1/pets"), "{\"name\":\"초코\",\"species\":\"DOG\"}").data().path("petId").asLong();
        jdbc.update("insert into session_pets(session_id, pet_id) values (?, ?)", sid, other);
        notifications.analysisFinished(p.household, sid, null, true);
        pushes.dispatch();
        assertEquals("보리, 초코의 3월 8일 오후 2:05 외출 기록을 확인해 보세요.", last(phone).path("body").asText());
        received.remove(received.size() - 1);
        notifications.analysisFinished(p.household, sid, null, false);
        send(p, put("/api/v1/users/me/notifications/read"), null);
        pushes.dispatch();
        assertEquals(1, received.size());
        // 보낸 뒤에 읽어도 다시 보내지 않는다
        long id = jdbc.queryForObject("select max(id) from notifications", Long.class);
        send(p, put("/api/v1/users/me/notifications/" + id + "/read"), null);
        pushes.dispatch();
        assertEquals(1, received.size());
    }

    @Test
    void N007_goneSubscriptionIsRemovedAndOtherFailuresAreRetriedThenDropped() throws Exception {
        Person p = person();
        subscribe(p, browser("/gone"));
        for (int gone : new int[] {404, 410}) {
            status = gone;
            subscribe(p, browser("/gone" + gone));
            notifications.analysisFinished(p.household, null, null, true);
            pushes.dispatch();
            assertEquals(0, count("push_subscriptions"));
            assertEquals(0, count("push_deliveries"));
        }
        received.clear();
        subscribe(p, browser("/slow"));
        status = 302; // 따라가지 않는다
        notifications.analysisFinished(p.household, null, null, true);
        pushes.dispatch();
        pushes.dispatch(); // 아직 때가 아니다
        assertEquals(1, received.size());
        String[] times = {"12:01:00", "12:06:00", "12:36:00", "13:30:00"};
        for (String t : times) {
            at("2026-03-09T" + t);
            pushes.dispatch();
        }
        assertEquals(4, received.size());
        assertTrue(received.stream().allMatch(r -> r.path.equals("/slow")));
        assertEquals(0, count("push_deliveries"));
        assertEquals(1, count("push_subscriptions"));

        // 다시 보내다 성공하면 끝난다
        status = 503;
        notifications.analysisFinished(p.household, null, null, true);
        pushes.dispatch();
        status = 201;
        at("2026-03-09T13:31:00");
        pushes.dispatch();
        pushes.dispatch();
        assertEquals(6, received.size());
    }

    // ---- 조용한 시간 ----

    @Test
    void N005_quietHoursDelayOnlyThePushAndBundleIt() throws Exception {
        Person p = person();
        long pet = pet(p);
        Browser phone = browser("/phone");
        subscribe(p, phone);
        assertEquals(200, send(p, put(SETTINGS), "{\"analysis\":true,\"deviation\":true,\"quietStart\":\"22:00\",\"quietEnd\":\"07:00\"}").status);
        at("2026-03-09T23:30:00");
        notifications.analysisFinished(p.household, null, pet, true);
        at("2026-03-10T06:59:00");
        notifications.baselineDeviation(p.household, null, pet, "pacingScore", 2.5);
        notifications.analysisFinished(p.household, null, pet, false);
        pushes.dispatch();
        assertTrue(received.isEmpty());
        assertEquals(3, send(p, get("/api/v1/users/me/notifications"), null).data().path("totalElements").asInt()); // 앱 안 알림은 바로 온다
        at("2026-03-10T07:00:00");
        notifications.analysisFinished(p.household, null, pet, true); // 조용한 시간이 끝난 뒤의 알림은 따로 간다
        pushes.dispatch();
        assertEquals(2, received.size());
        List<String> titles = new ArrayList<>();
        for (Received r : received) titles.add(om.readTree(open(phone, r.body)).path("title").asText());
        Collections.sort(titles);
        assertEquals(List.of("분석이 끝났어요", "새 알림 3개"), titles);

        // 한 개만 남았으면 묶지 않는다
        received.clear();
        at("2026-03-10T22:00:00");
        notifications.analysisFinished(p.household, null, pet, true);
        send(p, put("/api/v1/users/me/notifications/read"), null);
        notifications.analysisFinished(p.household, null, pet, false);
        at("2026-03-11T07:00:00");
        pushes.dispatch();
        assertEquals(1, received.size());
        assertEquals("분석하지 못했어요", last(phone).path("title").asText());

        // 서버가 하루 넘게 멈춰 있었으면 지난 소식은 보내지 않는다
        notifications.analysisFinished(p.household, null, pet, true);
        at("2026-03-12T08:00:00");
        pushes.dispatch();
        assertEquals(1, received.size());
    }

    @Test
    void N005_settingsKeepWhatOldScreensDoNotSend() throws Exception {
        Person p = person();
        String first = "{\"analysis\":true,\"deviation\":true,\"digest\":false,\"quietStart\":null,\"quietEnd\":null}";
        assertEquals(om.readTree(first), send(p, get(SETTINGS), null).data());
        String set = "{\"analysis\":true,\"deviation\":false,\"digest\":true,\"quietStart\":\"13:00\",\"quietEnd\":\"14:30\"}";
        assertEquals(om.readTree(set), send(p, put(SETTINGS), set).data());
        send(p, put(SETTINGS), "{\"analysis\":false,\"deviation\":false}");
        assertEquals(om.readTree(set.replace("\"analysis\":true", "\"analysis\":false")), send(p, get(SETTINGS), null).data());
        for (String bad : new String[] {"\"quietStart\":null", "\"quietStart\":\"14:30\"", "\"quietStart\":\"24:00\",\"quietEnd\":\"07:00\"", "\"quietStart\":\"9:00\",\"quietEnd\":\"10:00\""}) {
            Reply r = send(p, put(SETTINGS), "{\"analysis\":true,\"deviation\":true," + bad + "}");
            assertEquals(400, r.status, bad);
            assertEquals("INVALID_INPUT", r.code());
        }
        assertEquals(400, send(p, put(SETTINGS), "{\"analysis\":true}").status);
        JsonNode off = send(p, put(SETTINGS), "{\"analysis\":true,\"deviation\":true,\"digest\":false,\"quietStart\":null,\"quietEnd\":null}").data();
        assertEquals(om.readTree(first), off);
    }

    // ---- 하루 요약 ----

    @Test
    void N003_digestOnceADayOnlyWhenSomethingWasAnalyzed() throws Exception {
        Person p = person(), quiet = person(), off = person();
        for (Person x : List.of(p, quiet)) send(x, put(SETTINGS), "{\"analysis\":false,\"deviation\":false,\"digest\":true}");
        Browser phone = browser("/phone");
        subscribe(p, phone);
        long pet = pet(p);
        at("2026-03-08T23:59:00");
        analyzed(p, pet); // 어제 끝난 것
        at("2026-03-09T00:00:00");
        analyzed(p, pet);
        at("2026-03-09T19:00:00");
        analyzed(p, pet);
        analyzed(off, pet(off));
        at("2026-03-09T19:59:59");
        notifications.dailyDigest();
        assertEquals(0, digests());
        at("2026-03-09T20:00:10");
        notifications.dailyDigest();
        notifications.dailyDigest();
        assertEquals(1, digests());
        JsonNode item = send(p, get("/api/v1/users/me/notifications?type=DAILY_DIGEST"), null).data().at("/items/0");
        assertEquals("2026-03-09", item.path("date").asText());
        assertEquals(2, item.path("sessions").asInt());
        assertTrue(item.path("sessionId").isNull());
        assertTrue(item.path("petId").isNull());
        pushes.dispatch();
        assertEquals("오늘 분석이 끝난 외출이 2번 있어요.", last(phone).path("body").asText());

        // 20시 뒤에 끝난 외출로 늦게 만들지 않고, 다음 날 외출이 없으면 보내지 않는다
        at("2026-03-09T21:00:00");
        analyzed(p, pet);
        notifications.dailyDigest();
        at("2026-03-10T20:00:00");
        notifications.dailyDigest();
        assertEquals(1, digests());
    }

    private int digests() { return jdbc.queryForObject("select count(*) from notifications where type = 'DAILY_DIGEST'", Integer.class); }

    // ---- 함께하는 사람, 탈퇴 ----

    @Test
    void F003_M003_leavingStopsPushes() throws Exception {
        Person owner = person(), guest = person();
        Browser phone = browser("/phone");
        subscribe(guest, phone);
        String url = send(owner, post("/api/v1/households/" + owner.household + "/invites"), "{}").data().path("inviteUrl").asText();
        assertEquals(200, send(guest, post("/api/v1/invites/" + url.substring(url.lastIndexOf('/') + 1) + "/accept"), null).status);
        notifications.analysisFinished(owner.household, null, null, true);
        status = 500;
        pushes.dispatch();
        notifications.analysisFinished(owner.household, null, null, true);
        assertEquals(200, send(owner, delete("/api/v1/households/" + owner.household + "/members/" + guest.id), null).status);
        received.clear();
        at("2026-03-09T12:10:00");
        pushes.dispatch();
        assertTrue(received.isEmpty()); // 나간 가족의 소식은 보내지 않는다
        assertEquals(1, count("push_subscriptions")); // 새로 시작한 가구의 알림은 계속 받는다

        assertEquals(200, send(guest, delete("/api/v1/users/me"), "{\"password\":\"Passw0rd!\"}").status);
        assertEquals(0, count("push_subscriptions"));
    }

    private long analyzed(Person p, long pet) throws Exception {
        long scene = send(p, post("/api/v1/scenes"), "{\"name\":\"거실\"}").data().path("sceneId").asLong();
        long sid = send(p, post("/api/v1/sessions"), "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\",\"startedAt\":\"2026-03-01T10:00:00\"}").data().path("sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload", api = "/api/v1/internal/sessions/" + sid;
        String uploadId = send(p, post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").data().path("uploadId").asText();
        send(p, post(base + "/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}");
        send(null, post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"), null);
        assertEquals(200, send(null, post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token"),
            "{\"idempotencyKey\":\"pf-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":600}").status);
        return sid;
    }

    // ---- 브라우저가 하는 일(RFC 8291 받는 쪽) ----

    private static String open(Browser b, byte[] body) throws Exception {
        byte[] salt = Arrays.copyOf(body, 16), sender = Arrays.copyOfRange(body, 21, 86);
        assertEquals(65, body[20]);
        KeyAgreement ecdh = KeyAgreement.getInstance("ECDH");
        ecdh.init(b.keys.getPrivate());
        ecdh.doPhase(key(sender), true);
        byte[] info = ByteBuffer.allocate(144).put("WebPush: info\0".getBytes(StandardCharsets.US_ASCII)).put(b.raw()).put(sender).array();
        byte[] ikm = hkdf(b.auth, ecdh.generateSecret(), info, 32);
        Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(hkdf(salt, ikm, "Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII), 16), "AES"),
            new GCMParameterSpec(128, hkdf(salt, ikm, "Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII), 12)));
        byte[] plain = aes.doFinal(body, 86, body.length - 86);
        assertEquals(2, plain[plain.length - 1]);
        return new String(plain, 0, plain.length - 1, StandardCharsets.UTF_8);
    }

    private static byte[] hkdf(byte[] salt, byte[] secret, byte[] info, int length) throws Exception {
        return Arrays.copyOf(hmac(hmac(salt, secret), ByteBuffer.allocate(info.length + 1).put(info).put((byte) 1).array()), length);
    }

    private static byte[] hmac(byte[] key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static PublicKey key(byte[] raw) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        var curve = ((ECPublicKey) g.generateKeyPair().getPublic()).getParams();
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(
            new ECPoint(new BigInteger(1, Arrays.copyOfRange(raw, 1, 33)), new BigInteger(1, Arrays.copyOfRange(raw, 33, 65))), curve));
    }

    private static byte[] raw(ECPublicKey k) {
        byte[] out = new byte[65];
        out[0] = 4;
        byte[] x = k.getW().getAffineX().toByteArray(), y = k.getW().getAffineY().toByteArray();
        for (int i = 0; i < 32 && i < x.length; i++) out[32 - i] = x[x.length - 1 - i];
        for (int i = 0; i < 32 && i < y.length; i++) out[64 - i] = y[y.length - 1 - i];
        return out;
    }

    private static List<String> names(JsonNode n) {
        List<String> out = new ArrayList<>();
        n.fieldNames().forEachRemaining(out::add);
        return out;
    }
}
