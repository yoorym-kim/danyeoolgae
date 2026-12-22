package com.danyeoolgae.service;

import com.danyeoolgae.global.exception.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * M002 같은 이메일로 비밀번호를 반복해서 대입하지 못하게 한다.
 * API 서버가 한 대라 메모리에 둔다. 재시작하면 초기화되고, 서버가 늘면 Redis로 옮긴다.
 */
@Component
public class LoginAttempts {
    static final int MAX_FAILURES = 5;
    static final Duration WINDOW = Duration.ofMinutes(10);
    private static final int MAX_KEYS = 10_000;

    private record Attempts(int count, Instant until) {}

    private final Clock clock;
    /** 이메일을 바꿔 가며 보내도 메모리가 계속 늘지 않게 오래된 것부터 버린다. */
    private final Map<String, Attempts> attempts = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Attempts> eldest) { return size() > MAX_KEYS; }
    };

    public LoginAttempts(Clock clock) { this.clock = clock; }

    /** 비밀번호를 확인하기 전에 부른다. 동시에 여러 번 보내도 넘지 못하도록 먼저 센다. 없는 이메일도 똑같이 센다. */
    public synchronized void begin(String email) {
        String key = key(email);
        Instant now = clock.instant();
        Attempts a = attempts.get(key);
        if (a == null || !a.until.isAfter(now)) a = new Attempts(0, now.plus(WINDOW));
        if (a.count >= MAX_FAILURES) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS",
                "비밀번호를 여러 번 틀렸습니다. " + WINDOW.toMinutes() + "분 뒤에 다시 시도해 주세요.");
        }
        int count = a.count + 1;
        attempts.put(key, new Attempts(count, count == MAX_FAILURES ? now.plus(WINDOW) : a.until));
    }

    public synchronized void succeeded(String email) { attempts.remove(key(email)); }

    private static String key(String email) { return email.strip().toLowerCase(Locale.ROOT); }
}
