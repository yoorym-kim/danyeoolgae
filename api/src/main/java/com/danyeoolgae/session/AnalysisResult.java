package com.danyeoolgae.session;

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
    private LocalDateTime createdAt;

    protected AnalysisResult() {}

    public AnalysisResult(Long sessionId, String idempotencyKey, String modelVersion, String payload) {
        this.sessionId = sessionId;
        this.idempotencyKey = idempotencyKey;
        this.modelVersion = modelVersion;
        this.payload = payload;
        this.createdAt = LocalDateTime.now();
    }

    public Long getSessionId() { return sessionId; }
    public String getPayload() { return payload; }
}
