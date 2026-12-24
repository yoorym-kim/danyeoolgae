package com.danyeoolgae.service;

import com.danyeoolgae.global.jwt.JwtProvider;

import com.danyeoolgae.global.exception.ApiException;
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
import java.util.Locale;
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
    private final HouseholdService households;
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

    public AuthService(UserRepository users, HouseholdService households,
                       RefreshTokenRepository refreshTokens, PasswordEncoder encoder, JwtProvider jwt, ShareLinkRepository links, Clock clock,
                       LoginAttempts attempts, EmailCodes emailCodes,
                       @Value("${app.jwt.refresh-ttl-seconds}") long refreshTtlSeconds) {
        this.users = users;
        this.households = households;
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
    /** 처음 온 카카오 계정이면 tokens가 null이고, signupToken을 약관 동의와 함께 다시 보내야 가입된다. */
    public record KakaoResult(Tokens tokens, String signupToken) {}

    /** 가입할 수 있는 이메일이면 인증코드를 보낸다. */
    public EmailCodes.Sent sendEmailCode(String email) {
        checkAvailable(email = normalize(email));
        return emailCodes.send(EmailCodes.Purpose.SIGNUP, email);
    }

    private static String normalize(String email) { return email.strip().toLowerCase(Locale.ROOT); }

    private void checkAvailable(String email) {
        User u = users.findByEmail(email).orElse(null);
        if (u == null) return;
        if (u.isDeleted()) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_WITHDRAWN", "탈퇴한 이메일입니다. 탈퇴하고 " + DataCleanup.ACCOUNT_DAYS + "일이 지나면 다시 가입할 수 있습니다.");
        }
        throw new ApiException(HttpStatus.CONFLICT, "EMAIL_DUPLICATED", u.isKakao()
            ? "이미 카카오로 가입한 이메일입니다. 카카오 로그인으로 들어와 주세요."
            : "이미 가입된 이메일입니다. 이메일과 비밀번호로 로그인해 주세요.");
    }

    @Transactional
    public Signed signup(String email, String password, String nickname, String emailCode, boolean termsAgreed) {
        checkAvailable(email = normalize(email));
        emailCodes.use(EmailCodes.Purpose.SIGNUP, email, emailCode);
        User u = new User(email, encoder.encode(password), nickname);
        if (termsAgreed) u.agreeTerms(koreaNow());
        users.save(u);
        return new Signed(u.getId(), u.getEmail(), u.getNickname(), households.open(u));
    }

    /** 처음 온 계정은 저장하지 않고 약관 동의부터 받는다. */
    @Transactional
    public KakaoResult kakaoLogin(long kakaoId, String kakaoEmail) {
        String email = kakaoEmail == null ? null : normalize(kakaoEmail);
        User u = users.findByKakaoId(kakaoId).orElse(null);
        if (u == null) {
            checkKakaoEmail(email);
            return new KakaoResult(null, jwt.createKakaoSignupToken(kakaoId, email));
        }
        if (u.isDeleted()) {
            throw new ApiException(HttpStatus.CONFLICT, "ACCOUNT_WITHDRAWN", "탈퇴한 계정입니다. 탈퇴하고 " + DataCleanup.ACCOUNT_DAYS + "일이 지나면 다시 가입할 수 있습니다.");
        }
        // 이메일을 받기 전에 가입한 계정을 채운다. 같은 이메일을 이미 다른 계정이 쓰면 그대로 둔다
        if (u.getEmail() == null && email != null && users.findByEmail(email).isEmpty()) u.setEmail(email);
        return new KakaoResult(issue(u.getId()), null);
    }

    /** M002 이용약관에 동의한 카카오 계정을 만든다. 두 번 눌러 이미 만들어졌으면 그대로 로그인한다. */
    @Transactional
    public Tokens kakaoSignup(String signupToken) {
        JwtProvider.KakaoSignup k = jwt.parseKakaoSignupToken(signupToken);
        if (k == null) throw new ApiException(HttpStatus.BAD_REQUEST, "KAKAO_SIGNUP_EXPIRED", "가입 시간이 지났습니다. 카카오 로그인을 다시 해 주세요.");
        KakaoResult existing = kakaoLogin(k.kakaoId(), k.email());
        if (existing.tokens() != null) return existing.tokens();
        User u = User.ofKakao(k.kakaoId(), k.email());
        u.agreeTerms(koreaNow());
        users.save(u);
        households.open(u);
        return issue(u.getId());
    }

    /** 이메일로 가입한 계정과 합치지 않고 알린다. 한 이메일에 계정이 둘 생기면 기록이 나뉘어 보인다. */
    private void checkKakaoEmail(String email) {
        User u = email == null ? null : users.findByEmail(email).orElse(null);
        if (u == null) return;
        if (u.isDeleted()) checkAvailable(email);
        throw new ApiException(HttpStatus.CONFLICT, "EMAIL_DUPLICATED", u.isKakao()
            ? "다른 카카오 계정으로 가입한 이메일입니다. 그 계정으로 로그인해 주세요."
            : "이미 이메일로 가입한 계정이 있습니다. 이메일과 비밀번호로 로그인해 주세요.");
    }

    @Transactional
    public Tokens login(String email, String password) {
        attempts.begin(email = normalize(email));
        User u = users.findByEmail(email).filter(x -> !x.isDeleted()).orElse(null);
        // 없는 이메일과 카카오 계정도 비밀번호를 확인해, 응답 시간으로 가입 여부를 알 수 없게 한다
        String hash = u == null || u.getPasswordHash() == null ? unknownUserHash : u.getPasswordHash();
        if (!encoder.matches(password, hash) || hash.equals(unknownUserHash)) {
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

    /** M003 계정을 바로 닫는다. 혼자 쓰던 가구면 가구도 닫고 공유 링크를 폐기한 뒤 번호를 돌려주고, 파일은 커밋된 뒤에 지운다({@link DataCleanup}). 다른 사람이 남아 있으면 기록은 그대로 두고 null을 돌려준다. */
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
        LocalDateTime now = koreaNow();
        Long closed = households.withdraw(userId, now);
        u.delete(now);
        refreshTokens.deleteByUserId(userId);
        if (closed != null) links.revokeAll(closed, LocalDateTime.now(ZoneOffset.UTC));
        return closed;
    }

    /** M001 비밀번호를 바꾸려는 사람의 이메일로 인증코드를 보낸다. */
    public EmailCodes.Sent sendPasswordCode(Long userId) {
        return emailCodes.send(EmailCodes.Purpose.PASSWORD, withPassword(userId).getEmail());
    }

    public EmailCodes.Verified verifyPasswordCode(Long userId, String code) {
        return emailCodes.verify(EmailCodes.Purpose.PASSWORD, withPassword(userId).getEmail(), code);
    }

    /** 비밀번호를 바꾸고 모든 기기를 로그아웃한다. 바꾼 기기는 새 토큰으로 계속 쓴다. 이미 나간 액세스 토큰은 만료될 때까지(15분) 쓸 수 있다. */
    @Transactional
    public Tokens changePassword(Long userId, String password, String code) {
        if (!emailCodes.enabled()) throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "이메일 인증을 쓰지 않습니다.");
        User u = withPassword(userId);
        emailCodes.use(EmailCodes.Purpose.PASSWORD, u.getEmail(), code);
        u.setPasswordHash(encoder.encode(password));
        refreshTokens.deleteByUserId(userId);
        attempts.succeeded(u.getEmail());
        return issue(userId);
    }

    private User withPassword(Long userId) {
        User u = users.findById(userId).orElseThrow();
        if (u.getPasswordHash() == null) throw new ApiException(HttpStatus.CONFLICT, "NO_PASSWORD", "카카오로 로그인하는 계정에는 비밀번호가 없습니다.");
        return u;
    }

    private LocalDateTime koreaNow() { return LocalDateTime.now(clock.withZone(TimeConfig.KOREA)); }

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
