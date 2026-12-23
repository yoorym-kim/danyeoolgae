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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    /** 응답을 못 받고 바로 다시 보낸 요청까지 도용으로 보지 않는 시간. */
    static final long REUSE_GRACE_SECONDS = 10;

    private final UserRepository users;
    private final HouseholdRepository households;
    private final HouseholdMemberRepository members;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder encoder;
    private final JwtProvider jwt;
    private final ShareLinkRepository links;
    private final Clock clock;
    private final LoginAttempts attempts;
    private final EmailCodes emailCodes;
    private final long refreshTtlSeconds;
    private final String unknownUserHash;
    private final SecureRandom random = new SecureRandom();

    public AuthService(UserRepository users, HouseholdRepository households, HouseholdMemberRepository members,
                       RefreshTokenRepository refreshTokens, PasswordEncoder encoder, JwtProvider jwt, ShareLinkRepository links, Clock clock,
                       LoginAttempts attempts, EmailCodes emailCodes,
                       @Value("${app.jwt.refresh-ttl-seconds}") long refreshTtlSeconds) {
        this.users = users;
        this.households = households;
        this.members = members;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.jwt = jwt;
        this.links = links;
        this.clock = clock;
        this.attempts = attempts;
        this.emailCodes = emailCodes;
        this.refreshTtlSeconds = refreshTtlSeconds;
        this.unknownUserHash = encoder.encode("unknown-user");
    }

    public record Signed(long userId, String email, String nickname, long householdId) {}
    public record Tokens(String accessToken, String refreshToken, long expiresIn) {}

    /** 가입할 수 있는 이메일이면 확인 코드를 보낸다. */
    public void sendEmailCode(String email) {
        checkAvailable(email);
        emailCodes.send(email);
    }

    private void checkAvailable(String email) {
        if (users.findByEmail(email).filter(User::isDeleted).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_WITHDRAWN", "탈퇴한 이메일입니다. 탈퇴하고 " + DataCleanup.ACCOUNT_DAYS + "일이 지나면 다시 가입할 수 있습니다.");
        }
        if (users.existsByEmail(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_DUPLICATED", "이미 가입된 이메일입니다.");
        }
    }

    @Transactional
    public Signed signup(String email, String password, String nickname, String emailCode) {
        checkAvailable(email);
        emailCodes.verify(email, emailCode);
        User u = users.save(new User(email, encoder.encode(password), nickname));
        return new Signed(u.getId(), u.getEmail(), u.getNickname(), openHousehold(u));
    }

    private Long openHousehold(User u) {
        Household h = households.save(new Household(u.getNickname() == null ? "우리집" : u.getNickname() + "네"));
        members.save(new HouseholdMember(h.getId(), u.getId(), "OWNER"));
        return h.getId();
    }

    /** 처음이면 가입까지 한다. 카카오 이메일이 같아도 기존 이메일 계정과 합치지 않는다(주인이 같은지 확인할 수 없다). */
    @Transactional
    public Tokens kakaoLogin(long kakaoId) {
        User u = users.findByKakaoId(kakaoId).orElse(null);
        if (u == null) {
            u = users.save(User.ofKakao(kakaoId));
            openHousehold(u);
        } else if (u.isDeleted()) {
            throw new ApiException(HttpStatus.CONFLICT, "ACCOUNT_WITHDRAWN", "탈퇴한 계정입니다. 탈퇴하고 " + DataCleanup.ACCOUNT_DAYS + "일이 지나면 다시 가입할 수 있습니다.");
        }
        return issue(u.getId());
    }

    @Transactional
    public Tokens login(String email, String password) {
        attempts.begin(email);
        User u = users.findByEmail(email).filter(x -> !x.isDeleted()).orElse(null);
        // 없는 이메일도 비밀번호를 확인해, 응답 시간으로 가입 여부를 알 수 없게 한다
        boolean matches = encoder.matches(password, u == null ? unknownUserHash : u.getPasswordHash());
        if (u == null || !matches) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "이메일 또는 비밀번호가 올바르지 않습니다.");
        }
        attempts.succeeded(email);
        return issue(u.getId());
    }

    /** 한 번 쓴 토큰은 새 토큰으로 바꾼다. 이미 바꾼 토큰이 다시 오면 누군가 복사한 것으로 보고 모든 기기를 로그아웃한다. */
    @Transactional(noRollbackFor = ApiException.class)
    public Tokens refresh(String refreshToken) {
        LocalDateTime now = LocalDateTime.now();
        RefreshToken t = refreshTokens.findByTokenHash(hash(refreshToken)).filter(x -> !x.isExpired(now)).orElseThrow(AuthService::invalidToken);
        if (t.isRevoked()) {
            if (t.getRevokedAt() == null || t.getRevokedAt().isBefore(now.minusSeconds(REUSE_GRACE_SECONDS))) {
                refreshTokens.deleteByUserId(t.getUserId());
                log.warn("이미 바꾼 리프레시 토큰이 다시 쓰여 모든 기기를 로그아웃합니다. userId={}", t.getUserId());
            }
            throw invalidToken();
        }
        if (refreshTokens.revoke(t.getId(), now) == 0) throw invalidToken();
        return issue(t.getUserId());
    }

    private static ApiException invalidToken() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "유효하지 않은 토큰입니다.");
    }

    @Transactional
    public void logout(String refreshToken) {
        RefreshToken t = refreshTokens.findByTokenHash(hash(refreshToken))
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다."));
        refreshTokens.delete(t);
    }

    /** M003 계정과 가구를 바로 닫고 공유 링크를 폐기한다. 파일은 커밋된 뒤에 지운다({@link DataCleanup}). 가구 구성원은 아직 한 명뿐이다. */
    @Transactional
    public Long withdraw(Long userId, String password) {
        User u = users.findById(userId).orElseThrow();
        if (u.getPasswordHash() != null) { // 카카오로 가입했으면 확인할 비밀번호가 없다
            attempts.begin(u.getEmail());
            if (password == null || !encoder.matches(password, u.getPasswordHash())) {
                // 화면이 401을 받으면 토큰을 재발급하므로 400으로 알린다
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CREDENTIALS", "비밀번호가 올바르지 않습니다.");
            }
            attempts.succeeded(u.getEmail());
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
