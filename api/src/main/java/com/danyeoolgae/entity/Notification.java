package com.danyeoolgae.entity;

import jakarta.persistence.*;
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

    public Long getId() { return id; }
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
