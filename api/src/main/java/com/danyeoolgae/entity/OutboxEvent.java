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

    /** 구역 제안 요청. 이 메시지를 모르는 예전 워커가 꺼지지 않고 넘어가도록, 없는 세션 번호도 함께 보낸다. */
    public static OutboxEvent zonesRequested(ZoneSuggestion s) {
        return new OutboxEvent("ZONES_REQUESTED", "{\"zoneSuggestionId\":" + s.getId() + ",\"sessionId\":0,\"objectKey\":\"\"}");
    }

    public String getType() { return type; }
    public String getPayload() { return payload; }
    public Long getId() { return id; }
    public void markPublished() { this.published = true; }
}
