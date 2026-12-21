package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "share_links")
public class ShareLink {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long reportId;
    private String tokenHash;
    private String scope;
    private LocalDateTime expiresAt;
    private LocalDateTime revokedAt;
    private Integer accessCount;
    private LocalDateTime lastAccessedAt;
    private LocalDateTime createdAt;

    protected ShareLink() {}

    public ShareLink(Long reportId, String tokenHash, String scope, LocalDateTime expiresAt, LocalDateTime now) {
        this.reportId = reportId;
        this.tokenHash = tokenHash;
        this.scope = scope;
        this.expiresAt = expiresAt;
        this.accessCount = 0;
        this.createdAt = now;
    }

    public void revoke(LocalDateTime now) { if (revokedAt == null) revokedAt = now; }
    public void recordAccess(LocalDateTime now) { accessCount++; lastAccessedAt = now; }

    public Long getId() { return id; }
    public Long getReportId() { return reportId; }
    public String getScope() { return scope; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public LocalDateTime getRevokedAt() { return revokedAt; }
    public Integer getAccessCount() { return accessCount; }
    public LocalDateTime getLastAccessedAt() { return lastAccessedAt; }
}
