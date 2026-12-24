package com.danyeoolgae.service;

import com.danyeoolgae.config.TimeConfig;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.infra.push.WebPush;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * N007 브라우저 구독과 푸시 발송. 알림을 만들 때 보낼 시각(push_due_at)을 함께 저장하고, 여기서 차례가 된 것을 구독마다 하나씩 보낸다.
 * 보낼 것이 모두 DB에 있어 서버가 다시 떠도 이어 보낸다. 푸시 서버를 부르는 동안에는 트랜잭션을 잡지 않는다.
 */
@Service
public class PushService {
    /** 한 사람이 푸시를 받는 브라우저 수(제안값). 넘으면 오래된 것부터 지운다. */
    static final int MAX_PER_USER = 10;
    /** 실패한 뒤 다시 보낼 때까지(제안값). 모두 네 번 보내고 포기한다. */
    static final List<Duration> RETRY = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30));
    /** 서버가 오래 멈췄다 떠도 하루 지난 소식은 보내지 않는다. */
    private static final Duration STALE = Duration.ofDays(1);
    private static final int BATCH = 50;
    private static final DateTimeFormatter STARTED = DateTimeFormatter.ofPattern("M월 d일 a h:mm", Locale.KOREAN);
    private static final Logger log = LoggerFactory.getLogger(PushService.class);

    /** 화면의 서비스 워커가 받는 본문. url은 앱 안 경로, tag가 같으면 기기에서 앞의 알림을 바꾼다. */
    public record Message(String title, String body, String url, String tag) {}
    private record Due(long id, long userId, String type, Long sessionId, String pet, LocalDateTime startedAt, String day, Integer sessions, boolean read, boolean held, boolean stale) {}
    private record Delivery(long id, long subscriptionId, String payload, int attempts, String endpoint, String p256dh, String auth) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final WebPush push;
    private final ObjectMapper om;
    private final Clock clock;

    public PushService(JdbcTemplate jdbc, TransactionTemplate tx, WebPush push, ObjectMapper om, Clock clock) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.push = push;
        this.om = om;
        this.clock = clock;
    }

    /** 같은 브라우저에서 다른 사람이 로그인하면 구독을 그 사람 것으로 바꾼다. */
    public Long subscribe(Long userId, String endpoint, String p256dh, String auth) {
        if (!push.enabled()) throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "푸시 알림을 쓸 수 없습니다.");
        if (!push.accepts(endpoint, p256dh, auth)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "이 브라우저의 푸시 정보를 쓸 수 없습니다.");
        }
        try {
            return tx.execute(t -> save(userId, endpoint, p256dh, auth));
        } catch (DuplicateKeyException e) { // 같은 브라우저가 동시에 두 번 보냈다
            return tx.execute(t -> save(userId, endpoint, p256dh, auth));
        }
    }

    private Long save(Long userId, String endpoint, String p256dh, String auth) {
        List<Long> old = jdbc.queryForList("select id from push_subscriptions where endpoint = ? for update", Long.class, endpoint);
        if (!old.isEmpty()) {
            Long id = old.get(0);
            // 앞 사람에게 갈 알림이 새로 로그인한 사람에게 보이지 않게 한다
            jdbc.update("delete from push_deliveries where subscription_id in (select id from push_subscriptions where id = ? and user_id <> ?)", id, userId);
            jdbc.update("update push_subscriptions set user_id = ?, p256dh = ?, auth = ? where id = ?", userId, p256dh.strip(), auth.strip(), id);
            return id;
        }
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(c -> {
            var s = c.prepareStatement("insert into push_subscriptions(user_id, endpoint, p256dh, auth, created_at) values (?, ?, ?, ?, ?)", new String[] {"id"});
            s.setLong(1, userId);
            s.setString(2, endpoint);
            s.setString(3, p256dh.strip());
            s.setString(4, auth.strip());
            s.setTimestamp(5, Timestamp.valueOf(now()));
            return s;
        }, key);
        List<Long> mine = jdbc.queryForList("select id from push_subscriptions where user_id = ? order by id desc", Long.class, userId);
        mine.stream().skip(MAX_PER_USER).forEach(id -> jdbc.update("delete from push_subscriptions where id = ?", id));
        return key.getKey().longValue();
    }

    public void unsubscribe(Long userId, Long id) {
        if (jdbc.update("delete from push_subscriptions where id = ? and user_id = ?", id, userId) == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "구독을 찾을 수 없습니다.");
        }
    }

    /** 집에서 나간 사람에게 그 집의 소식을 보내지 않는다. 구독은 그 사람의 것이라 남긴다. */
    public void cancel(Long userId) {
        jdbc.update("update notifications set push_due_at = null where user_id = ? and push_due_at is not null", userId);
        jdbc.update("delete from push_deliveries where subscription_id in (select id from push_subscriptions where user_id = ?)", userId);
    }

    /** 탈퇴한 사람. */
    public void forget(Long userId) {
        cancel(userId);
        jdbc.update("delete from push_subscriptions where user_id = ?", userId);
    }

    @Scheduled(initialDelayString = "${app.push.interval-ms:2000}", fixedDelayString = "${app.push.interval-ms:2000}")
    public void dispatch() {
        if (!push.enabled()) return;
        LocalDateTime now = now();
        tx.executeWithoutResult(t -> prepare(now));
        send(now);
    }

    /** 차례가 된 알림을 구독마다의 발송으로 바꾼다. 조용한 시간이 끝나 한꺼번에 나갈 것은 하나로 묶는다. */
    private void prepare(LocalDateTime now) {
        Timestamp at = Timestamp.valueOf(now);
        List<Due> all = jdbc.query("select n.id, n.user_id, n.type, n.session_id, s.started_at, n.digest_date, n.digest_sessions, n.is_read,"
                + " coalesce(p.name, (select string_agg(x.name, ', ' order by x.id) from session_pets sp join pets x on x.id = sp.pet_id where sp.session_id = n.session_id)) as pet,"
                + " n.push_due_at > n.created_at as held, n.push_due_at < ? as stale"
                + " from notifications n left join pets p on p.id = n.pet_id left join sessions s on s.id = n.session_id where n.push_due_at <= ?"
                + " and n.user_id in (select user_id from notifications where push_due_at <= ? group by user_id order by min(push_due_at) limit " + BATCH + ")"
                + " order by n.user_id, n.id",
            (r, i) -> new Due(r.getLong("id"), r.getLong("user_id"), r.getString("type"), r.getObject("session_id", Long.class), r.getString("pet"),
                r.getObject("started_at", LocalDateTime.class),
                r.getString("digest_date"), r.getObject("digest_sessions", Integer.class), r.getBoolean("is_read"), r.getBoolean("held"), r.getBoolean("stale")),
            Timestamp.valueOf(now.minus(STALE)), at, at);
        Map<Long, List<Due>> byUser = new LinkedHashMap<>();
        for (Due d : all) {
            jdbc.update("update notifications set push_due_at = null where id = ?", d.id);
            if (!d.read && !d.stale) byUser.computeIfAbsent(d.userId, k -> new ArrayList<>()).add(d);
        }
        byUser.forEach((userId, list) -> {
            List<Due> held = list.stream().filter(Due::held).toList();
            List<Message> messages = new ArrayList<>();
            if (held.size() >= 2) messages.add(new Message("새 알림 " + held.size() + "개", "조용한 시간 동안 온 소식이에요.", "/notifications", "quiet"));
            else held.forEach(d -> messages.add(message(d)));
            list.stream().filter(d -> !d.held).forEach(d -> messages.add(message(d)));
            for (Message m : messages) {
                jdbc.update("insert into push_deliveries(subscription_id, payload, due_at) select id, ?, ? from push_subscriptions where user_id = ?",
                    json(m), at, userId);
            }
        });
    }

    private static Message message(Due d) {
        // 외출이 여러 번이면 어느 외출인지 알 수 있게 아이 이름과 시작 시각을 함께 적는다
        String which = (d.pet == null ? "" : d.pet + "의 ") + (d.startedAt == null ? "" : STARTED.format(d.startedAt) + " ");
        String url = d.sessionId == null ? "/sessions" : "/sessions/" + d.sessionId, tag = "notification-" + d.id;
        return switch (d.type) {
            case "ANALYSIS_DONE" -> new Message("분석이 끝났어요", which + "외출 기록을 확인해 보세요.", url, tag);
            case "ANALYSIS_FAILED" -> new Message("분석하지 못했어요", which + "외출 기록에서 다시 시도할 수 있어요.", url, tag);
            case "BASELINE_DEVIATION" -> new Message("평소와 다른 모습이 보였어요", which + "외출을 확인해 보세요.", url, tag);
            default -> new Message("오늘의 외출", "오늘 분석이 끝난 외출이 " + d.sessions + "번 있어요.", url, "digest-" + d.day);
        };
    }

    private void send(LocalDateTime now) {
        List<Delivery> due = jdbc.query("select d.id, d.subscription_id, d.payload, d.attempts, s.endpoint, s.p256dh, s.auth"
                + " from push_deliveries d join push_subscriptions s on s.id = d.subscription_id where d.due_at <= ? order by d.due_at, d.id limit " + BATCH,
            (r, i) -> new Delivery(r.getLong(1), r.getLong(2), r.getString(3), r.getInt(4), r.getString(5), r.getString(6), r.getString(7)), Timestamp.valueOf(now));
        // 응답이 느린 푸시 서버 하나가 나머지를 막지 않게 함께 보낸다
        List<CompletableFuture<Integer>> sent = due.stream()
            .map(d -> push.send(d.endpoint, d.p256dh, d.auth, d.payload).exceptionally(e -> 0)).toList();
        for (int i = 0; i < due.size(); i++) finish(due.get(i), sent.get(i).join(), now);
    }

    /** @param status 푸시 서버의 응답 코드. 연결하지 못했으면 0 */
    private void finish(Delivery d, int status, LocalDateTime now) {
        if (status / 100 == 2) {
            jdbc.update("delete from push_deliveries where id = ?", d.id);
        } else if (status == 404 || status == 410) { // 브라우저가 구독을 끊었다. 남은 발송도 함께 지워진다
            // 보내는 사이에 새 키로 다시 구독했으면 지우지 않는다
            jdbc.update("delete from push_subscriptions where id = ? and p256dh = ? and auth = ?", d.subscriptionId, d.p256dh, d.auth);
        } else if (d.attempts >= RETRY.size()) {
            log.warn("구독 {} 푸시를 {}번 보내지 못해 포기: 응답 {}", d.subscriptionId, d.attempts + 1, status);
            jdbc.update("delete from push_deliveries where id = ?", d.id);
        } else {
            log.info("구독 {} 푸시를 보내지 못함, 다시 보냅니다: 응답 {}", d.subscriptionId, status);
            jdbc.update("update push_deliveries set attempts = attempts + 1, due_at = ? where id = ?", Timestamp.valueOf(now.plus(RETRY.get(d.attempts))), d.id);
        }
    }

    private LocalDateTime now() { return LocalDateTime.now(clock.withZone(TimeConfig.KOREA)); }

    private String json(Message m) {
        try {
            return om.writeValueAsString(m);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
