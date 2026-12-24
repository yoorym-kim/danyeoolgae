package com.danyeoolgae.infra.push;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** N007 푸시 암호화(RFC 8291)와 서버 인증(RFC 8292), 보낼 수 있는 주소. 키는 모두 RFC 8291 부록 A의 공개된 예시다. */
class WebPushTest {
    private static final String SENDER_PUBLIC = "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
    private static final String SENDER_PRIVATE = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw";
    private static final String BROWSER_PUBLIC = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
    private static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";
    private static final String FCM = "https://fcm.googleapis.com/fcm/send/abc";

    private static byte[] b(String s) { return Base64.getUrlDecoder().decode(s); }
    private static WebPush push(String pub, String priv, boolean localhost) { return new WebPush(pub, priv, "https://front.example", localhost, Clock.systemUTC()); }

    @Test
    void N007_encryptsLikeRfc8291Example() throws Exception {
        byte[] body = PushEncryption.encrypt("When I grow up, I want to be a watermelon".getBytes(StandardCharsets.UTF_8), b(BROWSER_PUBLIC), b(AUTH),
            P256.publicKey(b(SENDER_PUBLIC)), P256.privateKey(b(SENDER_PRIVATE)), b("DGv6ra1nlYgDCS1FRnbzlw"));
        assertEquals("DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_"
            + "yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN", Base64.getUrlEncoder().withoutPadding().encodeToString(body));
        // 부록 A의 중간값: 비밀 값과 인증값으로 만든 IKM
        byte[] info = ("WebPush: info\0").getBytes(StandardCharsets.US_ASCII);
        byte[] full = java.nio.ByteBuffer.allocate(info.length + 130).put(info).put(b(BROWSER_PUBLIC)).put(b(SENDER_PUBLIC)).array();
        assertArrayEquals(b("S4lYMb_L0FxCeq0WhDx813KgSYqU26kOyzWUdsXYyrg"), PushEncryption.hkdf(b(AUTH), b("kyrL1jIIOHEzg3sM2ZWRHDRB62YACZhhSlknJ672kSs"), full, 32));
    }

    @Test
    void N007_everyMessageUsesNewKeyAndSalt() {
        byte[] text = "같은 글".getBytes(StandardCharsets.UTF_8);
        byte[] one = PushEncryption.encrypt(text, b(BROWSER_PUBLIC), b(AUTH)), two = PushEncryption.encrypt(text, b(BROWSER_PUBLIC), b(AUTH));
        assertFalse(java.util.Arrays.equals(one, 0, 86, two, 0, 86));
        assertEquals(PushEncryption.MAX_PLAINTEXT + 103, PushEncryption.encrypt(new byte[PushEncryption.MAX_PLAINTEXT], b(BROWSER_PUBLIC), b(AUTH)).length);
        assertThrows(IllegalArgumentException.class, () -> PushEncryption.encrypt(new byte[PushEncryption.MAX_PLAINTEXT + 1], b(BROWSER_PUBLIC), b(AUTH)));
    }

    @Test
    void N007_sendsOnlyToKnownPushServers() {
        WebPush p = push(SENDER_PUBLIC, SENDER_PRIVATE, false);
        for (String ok : new String[] {FCM, "https://updates.push.services.mozilla.com/wpush/v2/x", "https://web.push.apple.com/x", "https://wns2-par02p.notify.windows.com/w/?token=a%2fb",
            "https://fcm.googleapis.com:443/x"}) assertTrue(p.allowed(ok), ok);
        for (String no : new String[] {"http://fcm.googleapis.com/x", "https://fcm.googleapis.com.evil.example/x", "https://evilpush.apple.com/x", "https://push.apple.com/x",
            "https://fcm.googleapis.com@evil.example/x", "https://user@fcm.googleapis.com/x", "https://fcm.googleapis.com:8080/x", "https://169.254.169.254/latest", "http://localhost:80/x",
            "https://localhost/x", "file:///etc/passwd", "https://evil.example/#.push.apple.com", "", "::"}) assertFalse(p.allowed(no), no);
        assertTrue(push(SENDER_PUBLIC, SENDER_PRIVATE, true).allowed("http://localhost:9000/x"));
        assertFalse(push(SENDER_PUBLIC, SENDER_PRIVATE, true).allowed("http://localhost.evil.example/x"));
        assertTrue(p.send("http://localhost:1/x", BROWSER_PUBLIC, AUTH, "x").isCompletedExceptionally());
    }

    @Test
    void N007_badBrowserKeysAreRefused() {
        WebPush p = push(SENDER_PUBLIC, SENDER_PRIVATE, false);
        assertTrue(p.accepts(FCM, BROWSER_PUBLIC, AUTH));
        assertTrue(p.accepts(FCM, BROWSER_PUBLIC + "=", AUTH + "=="));
        String offCurve = BROWSER_PUBLIC.substring(0, 80) + "AAAAAAA";
        for (String key : new String[] {null, "", "가", AUTH, offCurve}) assertFalse(p.accepts(FCM, key, AUTH), key);
        for (String auth : new String[] {null, "", "!!", BROWSER_PUBLIC}) assertFalse(p.accepts(FCM, BROWSER_PUBLIC, auth), auth);
        assertFalse(p.accepts(FCM + "x".repeat(1000), BROWSER_PUBLIC, AUTH));
    }

    @Test
    void N007_offWithoutKeysAndLoudWhenKeysAreWrong() {
        assertFalse(push("", "", false).enabled());
        assertNull(push(SENDER_PUBLIC, "", false).publicKey());
        assertEquals(SENDER_PUBLIC, push(SENDER_PUBLIC, SENDER_PRIVATE, false).publicKey());
        for (String[] pair : new String[][] {{BROWSER_PUBLIC, SENDER_PRIVATE}, {"abc", SENDER_PRIVATE}, {SENDER_PUBLIC, "abc"}}) {
            var e = assertThrows(IllegalArgumentException.class, () -> push(pair[0], pair[1], false));
            assertFalse(e.getMessage().contains(SENDER_PRIVATE));
            assertNull(e.getCause());
        }
    }
}
