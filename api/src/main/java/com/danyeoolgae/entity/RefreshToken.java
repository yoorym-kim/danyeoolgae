package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long userId;
    private String tokenHash;
    private LocalDateTime expiresAt;
    private boolean revoked;
    private LocalDateTime revokedAt;

    protected RefreshToken() {}

    public RefreshToken(Long userId, String tokenHash, LocalDateTime expiresAt) {
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    public Long getUserId() { return userId; }
    public Long getId() { return id; }
    public boolean isRevoked() { return revoked; }
    /** 언제 바꿨는지 기록하기 전(V13 이전)에 바꾼 토큰은 null. */
    public LocalDateTime getRevokedAt() { return revokedAt; }
    public boolean isExpired(LocalDateTime now) { return !expiresAt.isAfter(now); }
}
