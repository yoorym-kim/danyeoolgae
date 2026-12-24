package com.danyeoolgae.infra.push;

import io.jsonwebtoken.Jwts;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 표준 Web Push(RFC 8030)로 브라우저의 푸시 서버에 보낸다. 서버는 VAPID(RFC 8292)로 신분을 밝힌다. 키가 비어 있으면 꺼진다.
 * 주소를 브라우저에서 받으므로, 내부 주소로 요청하게 만들 수 없도록 알려진 푸시 서버에만 https로 보내고 리다이렉트를 따라가지 않는다.
 */
@Component
public class WebPush {
    private static final List<String> HOSTS = List.of("fcm.googleapis.com", "*.push.services.mozilla.com", "*.push.apple.com", "*.notify.windows.com");
    /** 기기가 꺼져 있을 때 푸시 서버가 보관하는 시간. 하루가 지난 알림은 화면에서 보면 된다. */
    private static final Duration TTL = Duration.ofDays(1);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final String publicKey;
    private final ECPrivateKey privateKey;
    private final String subject;
    private final boolean allowLocalhost;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();

    public WebPush(@Value("${app.push.public-key:}") String publicKey, @Value("${app.push.private-key:}") String privateKey,
                   @Value("${app.public-url}") String publicUrl, @Value("${app.push.allow-localhost:false}") boolean allowLocalhost, Clock clock) {
        this.allowLocalhost = allowLocalhost;
        this.subject = publicUrl;
        this.clock = clock;
        if (publicKey.isBlank() || privateKey.isBlank()) {
            this.publicKey = null;
            this.privateKey = null;
            return;
        }
        ECPublicKey pub;
        try {
            pub = P256.publicKey(decode(publicKey));
            this.privateKey = P256.privateKey(decode(privateKey));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("VAPID 키의 모양이 틀렸습니다."); // 값이 로그에 남지 않게 원인을 붙이지 않는다
        }
        this.publicKey = Base64.getUrlEncoder().withoutPadding().encodeToString(P256.raw(pub));
        // 짝이 맞지 않으면 모든 푸시가 조용히 거절되므로 시작할 때 알아챈다
        if (!pair(pub, this.privateKey)) throw new IllegalArgumentException("VAPID_PUBLIC_KEY와 VAPID_PRIVATE_KEY가 짝이 아닙니다.");
    }

    private static boolean pair(ECPublicKey pub, ECPrivateKey priv) {
        try {
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initSign(priv);
            byte[] signed = s.sign();
            s.initVerify(pub);
            return s.verify(signed);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("VAPID 키를 확인하지 못했습니다.");
        }
    }

    public boolean enabled() { return privateKey != null; }

    /** 브라우저가 구독할 때 쓰는 키(base64url). 꺼져 있으면 null. */
    public String publicKey() { return publicKey; }

    /** 보낼 수 있는 주소와 키인지. */
    public boolean accepts(String endpoint, String p256dh, String auth) {
        if (endpoint == null || p256dh == null || auth == null || endpoint.length() > 1000 || !allowed(endpoint)) return false;
        try {
            P256.publicKey(decode(p256dh));
            return decode(auth).length == 16;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    boolean allowed(String endpoint) {
        URI u;
        try {
            u = new URI(endpoint);
        } catch (URISyntaxException e) {
            return false;
        }
        String host = u.getHost();
        if (host == null || u.getRawUserInfo() != null || u.getRawFragment() != null) return false;
        if (allowLocalhost && "http".equals(u.getScheme()) && (host.equals("localhost") || host.equals("127.0.0.1"))) return true;
        return "https".equals(u.getScheme()) && (u.getPort() == -1 || u.getPort() == 443)
            && HOSTS.stream().anyMatch(h -> h.startsWith("*") ? host.endsWith(h.substring(1)) : host.equals(h));
    }

    /** 푸시 서버의 응답 코드. 연결하지 못하면 예외로 끝난다. */
    public CompletableFuture<Integer> send(String endpoint, String p256dh, String auth, String payload) {
        try {
            if (!accepts(endpoint, p256dh, auth)) throw new IllegalArgumentException("보낼 수 없는 구독입니다.");
            URI u = URI.create(endpoint);
            byte[] body = PushEncryption.encrypt(payload.getBytes(StandardCharsets.UTF_8), decode(p256dh), decode(auth));
            String origin = u.getScheme() + "://" + u.getRawAuthority();
            HttpRequest request = HttpRequest.newBuilder(u).timeout(TIMEOUT)
                .header("TTL", String.valueOf(TTL.toSeconds()))
                .header("Content-Encoding", "aes128gcm")
                .header("Content-Type", "application/octet-stream")
                .header("Authorization", "vapid t=" + token(origin) + ", k=" + publicKey)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            return http.sendAsync(request, HttpResponse.BodyHandlers.discarding()).thenApply(HttpResponse::statusCode);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /** RFC 8292: 받는 푸시 서버(aud), 24시간 안의 만료, 연락할 주소(sub)에 ES256으로 서명한다. */
    private String token(String origin) {
        return Jwts.builder().header().type("JWT").and().audience().single(origin).expiration(Date.from(clock.instant().plus(Duration.ofHours(12))))
            .subject(subject).signWith(privateKey, Jwts.SIG.ES256).compact();
    }

    private static byte[] decode(String base64url) { return Base64.getUrlDecoder().decode(base64url.strip()); }
}
