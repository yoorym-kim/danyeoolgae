package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "notifications")
public class Notification {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long userId;
    private Long householdId;
    private String type;
    private Long sessionId;
    private Long petId;
    private String metric;
    private Double zScore;
    @Column(name = "is_read")
    private boolean read;
    private LocalDateTime createdAt;
    private LocalDate digestDate;
    private Integer digestSessions;
    /** 만들 때만 적고, 보낸 뒤에는 PushService가 비운다. 읽음 처리가 비운 값을 되살리지 않게 한다. */
    @Column(updatable = false)
    private LocalDateTime pushDueAt;

    protected Notification() {}

    public Notification(Long userId, Long householdId, String type, Long sessionId, Long petId, String metric, Double zScore,
                        LocalDateTime createdAt) {
        this.userId = userId;
        this.householdId = householdId;
        this.type = type;
        this.sessionId = sessionId;
        this.petId = petId;
        this.metric = metric;
        this.zScore = zScore;
        this.createdAt = createdAt;
    }

    /** N003 하루 요약. 외출 하나의 알림이 아니다. */
    public static Notification digest(Long userId, Long householdId, LocalDate date, int sessions, LocalDateTime createdAt) {
        Notification n = new Notification(userId, householdId, "DAILY_DIGEST", null, null, null, null, createdAt);
        n.digestDate = date;
        n.digestSessions = sessions;
        return n;
    }

    public Notification pushAt(LocalDateTime at) {
        this.pushDueAt = at;
        return this;
    }

    public Long getId() { return id; }
    public LocalDate getDigestDate() { return digestDate; }
    public Integer getDigestSessions() { return digestSessions; }
    public Long getUserId() { return userId; }
    public String getType() { return type; }
    public Long getSessionId() { return sessionId; }
    public Long getPetId() { return petId; }
    public String getMetric() { return metric; }
    public Double getZScore() { return zScore; }
    public boolean isRead() { return read; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void markRead() { this.read = true; }
}
