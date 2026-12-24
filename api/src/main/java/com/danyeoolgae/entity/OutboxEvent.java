package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** DB 상태 변경과 같은 트랜잭션에 쌓고, 별도 발행기가 SQS로 보낸다(outbox). */
@Entity
@Table(name = "outbox")
public class OutboxEvent {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String type;
    private String payload;
    private LocalDateTime createdAt;
    private boolean published;

    protected OutboxEvent() {}

    public OutboxEvent(String type, String payload) {
        this.type = type;
        this.payload = payload;
        this.createdAt = LocalDateTime.now();
    }

    /** 워커에게 보내는 분석 요청. */
    public static OutboxEvent analysisRequested(Session s) {
        return new OutboxEvent("ANALYSIS_REQUESTED", "{\"sessionId\":" + s.getId() + ",\"objectKey\":\"" + s.getObjectKey() + "\"}");
    }

    public String getType() { return type; }
    public String getPayload() { return payload; }
    public Long getId() { return id; }
    public void markPublished() { this.published = true; }
}
