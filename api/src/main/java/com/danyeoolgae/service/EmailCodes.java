package com.danyeoolgae.service;

import com.danyeoolgae.config.TimeConfig;
import com.danyeoolgae.global.exception.ApiException;
import io.swagger.v3.oas.annotations.media.Schema;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * M001 가입하거나 비밀번호를 바꾸려는 이메일이 본인 것인지 여섯 자리 코드로 확인한다. 메일 서버를 설정하지 않으면 확인 없이 가입한다.
 * API 서버가 한 대라 메모리에 둔다({@link LoginAttempts}와 같다). 재시작하면 코드를 다시 받아야 한다.
 */
@Component
public class EmailCodes {
    /** 메일이 늦게 오거나 앱을 오가는 시간을 감안한 값. 짧을수록 코드를 대입할 시간이 줄어든다. */
    static final Duration TTL = Duration.ofMinutes(10), RESEND_AFTER = Duration.ofMinutes(1);
    /** 인증한 뒤 비밀번호를 정하고 약관을 읽는 동안 만료되지 않게 늘려 주는 시간. */
    static final Duration VERIFIED_TTL = Duration.ofMinutes(30);
    static final int MAX_FAILURES = 5, DAILY_PER_EMAIL = 5, DAILY_TOTAL = 300; // 무료 메일 계정의 하루 발송 한도보다 낮게 둔다

    /** 가입하려고 받은 코드로 비밀번호를 바꾸거나 그 반대로 쓸 수 없게 나눈다. */
    public enum Purpose { SIGNUP, PASSWORD }

    public record Sent(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "코드를 쓸 수 있는 시간(초)") long expiresIn,
                       @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "다시 받을 수 있을 때까지(초)") long resendAfter) {}
    public record Verified(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "가입하거나 비밀번호를 바꿔야 하는 시간(초)") long expiresIn) {}

    private static final Logger log = LoggerFactory.getLogger(EmailCodes.class);

    private static final class Entry {
        String code;
        Instant sentAt, expiresAt;
        int sent, failures;
    }

    private final JavaMailSender mail;
    private final String from, publicUrl;
    private final boolean enabled;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    /** 하루 전체 한도가 있어 하루에 DAILY_TOTAL개를 넘지 않는다. */
    private final Map<String, Entry> entries = new HashMap<>();
    private LocalDate day;
    private int total;

    public EmailCodes(ObjectProvider<JavaMailSender> mail, @Value("${spring.mail.host:}") String host,
                      @Value("${spring.mail.username:}") String from, @Value("${app.public-url}") String publicUrl, Clock clock) {
        this.enabled = !host.isBlank();
        this.mail = enabled ? mail.getObject() : null;
        this.from = from;
        this.publicUrl = publicUrl;
        this.clock = clock;
    }

    public boolean enabled() { return enabled; }

    public Sent send(Purpose purpose, String email) {
        if (!enabled) throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "이메일 인증을 쓰지 않습니다.");
        String key = key(purpose, email), code = issue(key);
        try {
            mail.send(m -> {
                MimeMessageHelper h = new MimeMessageHelper(m, true, "UTF-8");
                h.setFrom(from, "다녀올개!");
                h.setTo(email);
                h.setSubject("[다녀올개!] 이메일 인증코드 " + code);
                h.setText(EmailCodeMail.text(purpose, code, TTL.toMinutes()), EmailCodeMail.html(purpose, code, TTL.toMinutes(), publicUrl));
            });
        } catch (MailException e) {
            log.warn("인증 메일을 보내지 못함: {}", e.getClass().getSimpleName());
            forget(key);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "MAIL_FAILED", "메일을 보내지 못했습니다. 주소를 확인하고 다시 시도해 주세요.");
        }
        return new Sent(TTL.toSeconds(), RESEND_AFTER.toSeconds());
    }

    private synchronized String issue(String key) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.now(clock.withZone(TimeConfig.KOREA));
        if (!today.equals(day)) {
            day = today;
            total = 0;
            entries.values().removeIf(e -> e.expiresAt.isBefore(now));
            entries.values().forEach(e -> e.sent = 0);
        }
        Entry e = entries.computeIfAbsent(key, k -> new Entry());
        if (e.code != null && e.sentAt.plus(RESEND_AFTER).isAfter(now)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "방금 인증코드를 보냈습니다. 1분 뒤에 다시 받을 수 있습니다.");
        }
        if (e.sent >= DAILY_PER_EMAIL || total >= DAILY_TOTAL) {
            if (e.sentAt == null) entries.remove(key);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "오늘은 인증코드를 더 보낼 수 없습니다. 내일 다시 시도해 주세요.");
        }
        total++;
        e.sent++;
        e.failures = 0;
        e.sentAt = now;
        e.expiresAt = now.plus(TTL);
        return e.code = "%06d".formatted(random.nextInt(1_000_000));
    }

    private synchronized void forget(String key) { entries.get(key).code = null; }

    /** 인증 단추. 코드는 가입하거나 바꿀 때 한 번 더 보내야 하므로 남겨 두고, 마저 입력할 시간을 준다. */
    public synchronized Verified verify(Purpose purpose, String email, String code) {
        if (!enabled) throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "이메일 인증을 쓰지 않습니다.");
        check(purpose, email, code).expiresAt = clock.instant().plus(VERIFIED_TTL);
        return new Verified(VERIFIED_TTL.toSeconds());
    }

    /** 가입하거나 비밀번호를 바꿀 때 쓴다. 맞으면 코드를 없애 한 번만 쓰게 한다. */
    public synchronized void use(Purpose purpose, String email, String code) {
        if (enabled) check(purpose, email, code).code = null;
    }

    /** 틀린 횟수는 인증 단추와 마지막 단추를 합쳐 센다. 다시 받으면 앞서 받은 코드와 인증은 쓸 수 없다. */
    private Entry check(Purpose purpose, String email, String code) {
        Entry e = entries.get(key(purpose, email));
        if (e == null || e.code == null || !e.expiresAt.isAfter(clock.instant()) || e.failures >= MAX_FAILURES) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMAIL_CODE_EXPIRED", "인증코드가 만료됐습니다. 새로 받아 주세요.");
        }
        if (!e.code.equals(code)) {
            e.failures++;
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMAIL_CODE_INVALID", "인증코드가 올바르지 않습니다.");
        }
        return e;
    }

    private static String key(Purpose purpose, String email) { return purpose + ":" + email.strip().toLowerCase(Locale.ROOT); }
}
