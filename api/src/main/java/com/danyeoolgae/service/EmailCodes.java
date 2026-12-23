package com.danyeoolgae.service;

import com.danyeoolgae.config.TimeConfig;
import com.danyeoolgae.global.exception.ApiException;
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
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * M001 가입하려는 이메일이 본인 것인지 여섯 자리 코드로 확인한다. 메일 서버를 설정하지 않으면 확인 없이 가입한다.
 * API 서버가 한 대라 메모리에 둔다({@link LoginAttempts}와 같다). 재시작하면 코드를 다시 받아야 한다.
 */
@Component
public class EmailCodes {
    static final Duration TTL = Duration.ofMinutes(10), RESEND_AFTER = Duration.ofMinutes(1);
    static final int MAX_FAILURES = 5, DAILY_PER_EMAIL = 5, DAILY_TOTAL = 300; // 무료 메일 계정의 하루 발송 한도보다 낮게 둔다

    private static final Logger log = LoggerFactory.getLogger(EmailCodes.class);

    private static final class Entry {
        String code;
        Instant sentAt;
        int sent, failures;
    }

    private final JavaMailSender mail;
    private final String from;
    private final boolean enabled;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    /** 하루 전체 한도가 있어 하루에 DAILY_TOTAL개를 넘지 않는다. */
    private final Map<String, Entry> entries = new HashMap<>();
    private LocalDate day;
    private int total;

    public EmailCodes(ObjectProvider<JavaMailSender> mail, @Value("${spring.mail.host:}") String host,
                      @Value("${spring.mail.username:}") String from, Clock clock) {
        this.enabled = !host.isBlank();
        this.mail = enabled ? mail.getObject() : null;
        this.from = from;
        this.clock = clock;
    }

    public boolean enabled() { return enabled; }

    public void send(String email) {
        if (!enabled) throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "이메일 확인을 쓰지 않습니다.");
        String code = issue(key(email));
        SimpleMailMessage m = new SimpleMailMessage();
        m.setFrom(from);
        m.setTo(email);
        m.setSubject("[다녀올개!] 가입 확인 코드 " + code);
        m.setText("가입 화면에 아래 코드를 입력해 주세요.\n\n" + code + "\n\n" + TTL.toMinutes() + "분 동안 쓸 수 있어요. 가입한 적이 없다면 이 메일을 무시해 주세요.");
        try {
            mail.send(m);
        } catch (MailException e) {
            log.warn("가입 확인 메일을 보내지 못함: {}", e.getClass().getSimpleName());
            forget(key(email));
            throw new ApiException(HttpStatus.BAD_GATEWAY, "MAIL_FAILED", "메일을 보내지 못했습니다. 주소를 확인하고 다시 시도해 주세요.");
        }
    }

    private synchronized String issue(String key) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.now(clock.withZone(TimeConfig.KOREA));
        if (!today.equals(day)) {
            day = today;
            total = 0;
            entries.values().removeIf(e -> e.sentAt.plus(TTL).isBefore(now));
            entries.values().forEach(e -> e.sent = 0);
        }
        Entry e = entries.computeIfAbsent(key, k -> new Entry());
        if (e.code != null && e.sentAt.plus(RESEND_AFTER).isAfter(now)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "방금 코드를 보냈습니다. 1분 뒤에 다시 받을 수 있습니다.");
        }
        if (e.sent >= DAILY_PER_EMAIL || total >= DAILY_TOTAL) {
            if (e.sentAt == null) entries.remove(key);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "오늘은 코드를 더 보낼 수 없습니다. 내일 다시 시도해 주세요.");
        }
        total++;
        e.sent++;
        e.failures = 0;
        e.sentAt = now;
        return e.code = "%06d".formatted(random.nextInt(1_000_000));
    }

    private synchronized void forget(String key) { entries.get(key).code = null; }

    /** 맞으면 코드를 없애 한 번만 쓰게 한다. 여러 번 틀리면 새로 받아야 한다. */
    public synchronized void verify(String email, String code) {
        if (!enabled) return;
        Entry e = entries.get(key(email));
        if (e == null || e.code == null || e.sentAt.plus(TTL).isBefore(clock.instant()) || e.failures >= MAX_FAILURES) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMAIL_CODE_EXPIRED", "코드를 새로 받아 주세요.");
        }
        if (!e.code.equals(code)) {
            e.failures++;
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMAIL_CODE_INVALID", "코드가 올바르지 않습니다.");
        }
        e.code = null;
    }

    private static String key(String email) { return email.strip().toLowerCase(Locale.ROOT); }
}
