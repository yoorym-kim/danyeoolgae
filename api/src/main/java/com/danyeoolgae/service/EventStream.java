package com.danyeoolgae.service;

import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.io.IOException;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * V005 열어 둔 화면에 바뀐 것을 보낸다(SSE). 서버가 한 대라 연결을 메모리에 둔다.
 * 놓친 이벤트를 다시 보내지 않으므로, 화면은 다시 연결하면 필요한 값을 새로 조회한다.
 */
@Component
public class EventStream {
    /** 액세스 토큰과 같은 15분마다 끊어, 탈퇴하거나 로그아웃한 화면에 계속 보내지 않는다. */
    static final long TIMEOUT_MS = 15 * 60 * 1000;
    static final int MAX_PER_USER = 5;

    /** 가구의 외출 상태나 진행률이 바뀜. */
    public record SessionChanged(Long householdId, StatusData data) {
        public static SessionChanged of(Session s) {
            return new SessionChanged(s.getHouseholdId(), new StatusData(s.getId(), s.getStatus(), s.getProgress()));
        }
    }
    public record StatusData(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SessionStatus status,
                             @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Double progress) {}
    /** 다른 가구로 옮겼거나 탈퇴함. */
    public record HouseholdChanged(Long userId) {}
    public record AlertCreated(Long userId, String type, Long sessionId) {}

    private record Client(Long userId, Long householdId, SseEmitter emitter) {}

    private final Map<Long, Deque<Client>> clients = new ConcurrentHashMap<>();
    // 느린 화면이 요청 스레드와 DB 연결을 붙잡지 않게 따로 보낸다. 스레드가 하나라 순서가 바뀌지 않는다
    private final ExecutorService sender = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("sse").daemon().factory());

    public SseEmitter open(Long userId, Long householdId) {
        Client c = new Client(userId, householdId, new SseEmitter(TIMEOUT_MS));
        c.emitter.onCompletion(() -> remove(c));
        c.emitter.onTimeout(c.emitter::complete);
        c.emitter.onError(e -> remove(c));
        // remove가 빈 목록을 지우는 것과 겹쳐도 잃지 않게 compute 안에서 넣는다
        Deque<Client> mine = clients.compute(userId, (k, old) -> {
            Deque<Client> d = old == null ? new ConcurrentLinkedDeque<>() : old;
            d.add(c);
            return d;
        });
        while (mine.size() > MAX_PER_USER) {
            Client oldest = mine.poll();
            if (oldest != null) oldest.emitter.complete();
        }
        send(c, SseEmitter.event().comment("connected"));
        return c.emitter;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void on(SessionChanged e) {
        clients.values().stream().flatMap(Collection::stream).filter(c -> c.householdId.equals(e.householdId))
            .forEach(c -> send(c, SseEmitter.event().name("session.status").data(e.data, MediaType.APPLICATION_JSON)));
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void on(AlertCreated e) {
        clients.getOrDefault(e.userId, new ConcurrentLinkedDeque<>())
            .forEach(c -> send(c, SseEmitter.event().name("alert.created")
                .data(new AlertData(e.type, e.sessionId), MediaType.APPLICATION_JSON)));
    }

    /** 떠난 가구의 소식을 더 받지 않게 끊는다. 화면은 다시 연결하면서 새 가구로 바뀐다. */
    @TransactionalEventListener(fallbackExecution = true)
    public void on(HouseholdChanged e) {
        List.copyOf(clients.getOrDefault(e.userId, new ConcurrentLinkedDeque<>())).forEach(c -> c.emitter.complete());
    }
    public record AlertData(String type, Long sessionId) {}

    /** 중간의 프록시가 조용한 연결을 끊지 않게 하고, 닫힌 화면을 찾아 지운다. */
    @Scheduled(fixedDelay = 20_000)
    void ping() {
        clients.values().stream().flatMap(Collection::stream).forEach(c -> send(c, SseEmitter.event().comment("ping")));
    }

    /** 배포할 때 열린 연결을 기다리느라 서버가 늦게 꺼지지 않게 한다. */
    @EventListener(ContextClosedEvent.class)
    public void close() {
        clients.values().stream().flatMap(Collection::stream).toList().forEach(c -> c.emitter.complete());
        sender.shutdown();
    }

    private void send(Client c, SseEmitter.SseEventBuilder event) {
        if (sender.isShutdown()) return;
        sender.execute(() -> {
            try {
                c.emitter.send(event);
            } catch (IOException | IllegalStateException e) {
                remove(c); // 화면이 닫혔다
            }
        });
    }

    private void remove(Client c) {
        clients.computeIfPresent(c.userId, (k, mine) -> {
            mine.remove(c);
            return mine.isEmpty() ? null : mine;
        });
    }

    int connected() { return clients.values().stream().mapToInt(Collection::size).sum(); }
}
