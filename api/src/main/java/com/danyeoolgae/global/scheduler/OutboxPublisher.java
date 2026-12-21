package com.danyeoolgae.global.scheduler;

import com.danyeoolgae.infra.queue.AnalysisQueue;

import com.danyeoolgae.entity.OutboxEvent;
import com.danyeoolgae.repository.OutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * outbox에 쌓인 이벤트를 큐로 보낸다. 상태 변경과 같은 트랜잭션에 기록된 이벤트만 발행하므로
 * DB는 ENDED인데 메시지가 없거나, 그 반대인 상황을 막는다. 발행 실패 시 다음 주기에 다시 보낸다(최소 1회 전달).
 */
@Component
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private final OutboxRepository outbox;
    private final AnalysisQueue queue;

    public OutboxPublisher(OutboxRepository outbox, AnalysisQueue queue) {
        this.outbox = outbox;
        this.queue = queue;
    }

    @Scheduled(fixedDelayString = "${app.queue.publish-interval-ms:2000}")
    @Transactional
    public void publishPending() {
        for (OutboxEvent e : outbox.findTop50ByPublishedFalseOrderByIdAsc()) {
            try {
                queue.send(e.getPayload());
                e.markPublished();
            } catch (RuntimeException ex) {
                log.warn("outbox {} 발행 실패, 다음 주기에 재시도: {}", e.getId(), ex.getMessage());
                return;
            }
        }
    }
}
