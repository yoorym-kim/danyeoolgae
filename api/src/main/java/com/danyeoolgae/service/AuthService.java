package com.danyeoolgae.service;

import com.danyeoolgae.global.jwt.JwtProvider;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.entity.Household;
import com.danyeoolgae.entity.HouseholdMember;
import com.danyeoolgae.repository.HouseholdMemberRepository;
import com.danyeoolgae.repository.HouseholdRepository;
import com.danyeoolgae.entity.RefreshToken;
import com.danyeoolgae.repository.RefreshTokenRepository;
import com.danyeoolgae.repository.ShareLinkRepository;
import com.danyeoolgae.config.TimeConfig;
import com.danyeoolgae.entity.User;
import com.danyeoolgae.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private final UserRepository users;
    private final HouseholdRepository households;
    private final HouseholdMemberRepository members;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder encoder;
    private final JwtProvider jwt;
    private final ShareLinkRepository links;
    private final Clock clock;
    private final long refreshTtlSeconds;
    private final SecureRandom random = new SecureRandom();

    public AuthService(UserRepository users, HouseholdRepository households, HouseholdMemberRepository members,
                       RefreshTokenRepository refreshTokens, PasswordEncoder encoder, JwtProvider jwt, ShareLinkRepository links, Clock clock,
                       @Value("${app.jwt.refresh-ttl-seconds}") long refreshTtlSeconds) {
        this.users = users;
        this.households = households;
        this.members = members;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.jwt = jwt;
        this.links = links;
        this.clock = clock;
        this.refreshTtlSeconds = refreshTtlSeconds;
    }

    public record Signed(long userId, String email, String nickname, long householdId) {}
    public record Tokens(String accessToken, String refreshToken, long expiresIn) {}

    @Transactional
    public Signed signup(String email, String password, String nickname) {
        if (users.findByEmail(email).filter(User::isDeleted).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_WITHDRAWN", "탈퇴한 이메일입니다. 탈퇴하고 " + DataCleanup.ACCOUNT_DAYS + "일이 지나면 다시 가입할 수 있습니다.");
        }
        if (users.existsByEmail(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_DUPLICATED", "이미 가입된 이메일입니다.");
        }
        User u = users.save(new User(email, encoder.encode(password), nickname));
        Household h = households.save(new Household(nickname == null ? "우리집" : nickname + "네"));
        members.save(new HouseholdMember(h.getId(), u.getId(), "OWNER"));
        return new Signed(u.getId(), u.getEmail(), u.getNickname(), h.getId());
    }

    @Transactional
    public Tokens login(String email, String password) {
        User u = users.findByEmail(email)
            .filter(x -> !x.isDeleted() && encoder.matches(password, x.getPasswordHash()))
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "이메일 또는 비밀번호가 올바르지 않습니다."));
        return issue(u.getId());
    }

    @Transactional
    public Tokens refresh(String refreshToken) {
        RefreshToken t = refreshTokens.findByTokenHash(hash(refreshToken))
            .filter(RefreshToken::isUsable)
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "유효하지 않은 토큰입니다."));
        t.revoke(); // 재사용 방지: 한 번 쓰면 폐기하고 새로 발급
        return issue(t.getUserId());
    }

    @Transactional
    public void logout(String refreshToken) {
        RefreshToken t = refreshTokens.findByTokenHash(hash(refreshToken))
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다."));
        t.revoke();
    }

    /** M003 계정과 가구를 바로 닫고 공유 링크를 폐기한다. 파일은 커밋된 뒤에 지운다({@link DataCleanup}). 가구 구성원은 아직 한 명뿐이다. */
    @Transactional
    public Long withdraw(Long userId, String password) {
        User u = users.findById(userId).orElseThrow();
        if (!encoder.matches(password, u.getPasswordHash())) {
            // 화면이 401을 받으면 토큰을 재발급하므로 400으로 알린다
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CREDENTIALS", "비밀번호가 올바르지 않습니다.");
        }
        LocalDateTime now = LocalDateTime.now(clock.withZone(TimeConfig.KOREA));
        Long householdId = members.findByUserId(userId).orElseThrow().getHouseholdId();
        u.delete(now);
        households.findById(householdId).orElseThrow().delete(now);
        refreshTokens.deleteByUserId(userId);
        links.revokeAll(householdId, LocalDateTime.now(ZoneOffset.UTC));
        return householdId;
    }

    private Tokens issue(long userId) {
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        refreshTokens.save(new RefreshToken(userId, hash(refresh), LocalDateTime.now().plusSeconds(refreshTtlSeconds)));
        return new Tokens(jwt.createAccessToken(userId), refresh, jwt.accessTtlSeconds());
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
