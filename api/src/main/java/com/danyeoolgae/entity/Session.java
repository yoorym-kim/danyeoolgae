package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "sessions")
public class Session {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long householdId;
    private Long sceneId;
    private String mode;
    @Enumerated(EnumType.STRING)
    private SessionStatus status;
    private Integer plannedMinutes;
    private LocalDateTime startedAt;
    private LocalDateTime createdAt;
    private String objectKey;
    private String uploadId;
    private String contentType;
    private Long sizeBytes;
    private Integer partSize;
    private Integer totalParts;
    private Double progress;
    private String modelVersion;
    private LocalDateTime filesDeletedAt;
    private String zonesJson;
    /** 분석이 끝난 시각(한국 시각). */
    private LocalDateTime analyzedAt;

    protected Session() {}

    public Session(Long householdId, Long sceneId, String mode, Integer plannedMinutes, LocalDateTime startedAt, LocalDateTime now) {
        this.householdId = householdId;
        this.sceneId = sceneId;
        this.mode = mode;
        this.status = SessionStatus.PLANNED;
        this.plannedMinutes = plannedMinutes;
        this.startedAt = startedAt;
        this.createdAt = now;
    }

    /** 허용되지 않은 전이는 IllegalStateException. */
    public void moveTo(SessionStatus next) {
        if (!status.canMoveTo(next)) throw new IllegalStateException(status + " → " + next);
        this.status = next;
    }

    public void changeStart(LocalDateTime startedAt) { this.startedAt = startedAt; }

    public void startUpload(String objectKey, String uploadId, String contentType, long sizeBytes, int partSize, int totalParts) {
        this.objectKey = objectKey;
        this.uploadId = uploadId;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.partSize = partSize;
        this.totalParts = totalParts;
    }

    public void clearUpload() {
        this.objectKey = null;
        this.uploadId = null;
        this.contentType = null;
        this.sizeBytes = null;
        this.partSize = null;
        this.totalParts = null;
    }

    /** 이 영상 화면에 맞춰 정한 구역. null이면 장면의 구역을 쓴다. */
    public String getZonesJson() { return zonesJson; }
    public void setZonesJson(String zonesJson) { this.zonesJson = zonesJson; }
    public void setProgress(double progress) { this.progress = progress; }
    public void finishAnalysis(String modelVersion, LocalDateTime now) {
        this.modelVersion = modelVersion;
        this.progress = 1.0;
        this.analyzedAt = now;
    }
    public Double getProgress() { return progress; }
    public String getModelVersion() { return modelVersion; }

    public Long getId() { return id; }
    public Long getHouseholdId() { return householdId; }
    public Long getSceneId() { return sceneId; }
    public String getMode() { return mode; }
    public SessionStatus getStatus() { return status; }
    /** 한국 시각. */
    public LocalDateTime getCreatedAt() { return createdAt; }
    /** 영상과 캡처를 지운 시각. 아직 있으면 null. */
    public LocalDateTime getFilesDeletedAt() { return filesDeletedAt; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public String getObjectKey() { return objectKey; }
    public String getUploadId() { return uploadId; }
    public Integer getPartSize() { return partSize; }
    public Integer getTotalParts() { return totalParts; }
}
