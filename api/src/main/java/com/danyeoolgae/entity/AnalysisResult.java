package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "analysis_results")
public class AnalysisResult {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sessionId;
    private String idempotencyKey;
    private String modelVersion;
    @Column(columnDefinition = "TEXT")
    private String payload;
    private Integer durationSec;
    private LocalDateTime createdAt;

    protected AnalysisResult() {}

    public AnalysisResult(Long sessionId, String idempotencyKey, String modelVersion, String payload, int durationSec) {
        this.sessionId = sessionId;
        this.idempotencyKey = idempotencyKey;
        this.modelVersion = modelVersion;
        this.payload = payload;
        this.durationSec = durationSec;
        this.createdAt = LocalDateTime.now();
    }

    public Long getSessionId() { return sessionId; }
    public String getPayload() { return payload; }
    public Integer getDurationSec() { return durationSec; }
}
