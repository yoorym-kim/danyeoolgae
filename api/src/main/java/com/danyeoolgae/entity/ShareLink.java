package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "share_links")
public class ShareLink {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long reportId;
    private Long sessionId;
    private Long petId;
    private String tokenHash;
    private String scope;
    private LocalDateTime expiresAt;
    private LocalDateTime revokedAt;
    private Integer accessCount;
    private LocalDateTime lastAccessedAt;
    private LocalDateTime createdAt;
    private String clipsJson;

    protected ShareLink() {}

    public ShareLink(Long reportId, String tokenHash, String scope, LocalDateTime expiresAt, LocalDateTime now) {
        this.reportId = reportId;
        this.tokenHash = tokenHash;
        this.scope = scope;
        this.expiresAt = expiresAt;
        this.accessCount = 0;
        this.createdAt = now;
    }

    /** 외출 하나의 리포트를 여는 링크. */
    public static ShareLink ofSession(Long sessionId, Long petId, String tokenHash, LocalDateTime expiresAt, LocalDateTime now) {
        ShareLink l = new ShareLink(null, tokenHash, "SUMMARY", expiresAt, now);
        l.sessionId = sessionId;
        l.petId = petId;
        return l;
    }

    /** 소유자가 고른 대표 장면을 담는다. */
    public ShareLink withClips(String clipsJson) {
        this.clipsJson = clipsJson;
        return this;
    }

    public void revoke(LocalDateTime now) { if (revokedAt == null) revokedAt = now; }
    public void recordAccess(LocalDateTime now) { accessCount++; lastAccessedAt = now; }

    /** 대표 장면. 사진 없이 공유했으면 null. */
    public String getClipsJson() { return clipsJson; }
    public Long getId() { return id; }
    /** 기간 리포트의 링크. 외출 리포트의 링크면 null이고 sessionId와 petId가 있다. */
    public Long getReportId() { return reportId; }
    public Long getSessionId() { return sessionId; }
    public Long getPetId() { return petId; }
    public String getScope() { return scope; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public LocalDateTime getRevokedAt() { return revokedAt; }
    public Integer getAccessCount() { return accessCount; }
    public LocalDateTime getLastAccessedAt() { return lastAccessedAt; }
}
