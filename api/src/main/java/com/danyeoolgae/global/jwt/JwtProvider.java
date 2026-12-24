package com.danyeoolgae.global.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class JwtProvider {
    private final SecretKey key;
    private final long accessTtlSeconds;

    public JwtProvider(@Value("${app.jwt.secret}") String secret,
                       @Value("${app.jwt.access-ttl-seconds}") long accessTtlSeconds) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessTtlSeconds = accessTtlSeconds;
    }

    public String createAccessToken(long userId) {
        Date now = new Date();
        return Jwts.builder()
            .subject(Long.toString(userId))
            .issuedAt(now)
            .expiration(new Date(now.getTime() + accessTtlSeconds * 1000))
            .signWith(key)
            .compact();
    }

    private static final String KAKAO = "kakao:";
    private static final long KAKAO_SIGNUP_TTL_MS = 30 * 60 * 1000;

    /** 약관에 동의하기 전까지 카카오 계정을 저장하지 않고 화면에 맡겨 두는 표. subject가 숫자가 아니라 액세스 토큰으로는 쓸 수 없다. */
    public String createKakaoSignupToken(long kakaoId, String email) {
        Date now = new Date();
        return Jwts.builder().subject(KAKAO + kakaoId).claim("email", email).issuedAt(now)
            .expiration(new Date(now.getTime() + KAKAO_SIGNUP_TTL_MS)).signWith(key).compact();
    }

    public record KakaoSignup(long kakaoId, String email) {}

    /** 유효하지 않으면 null. 액세스 토큰도 받지 않는다. */
    public KakaoSignup parseKakaoSignupToken(String token) {
        try {
            Claims c = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
            if (!c.getSubject().startsWith(KAKAO)) return null;
            return new KakaoSignup(Long.parseLong(c.getSubject().substring(KAKAO.length())), c.get("email", String.class));
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }

    /** 유효하면 userId, 아니면 null. */
    public Long parseUserId(String token) {
        try {
            Claims c = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
            return Long.valueOf(c.getSubject());
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }

    public long accessTtlSeconds() { return accessTtlSeconds; }
}
