package com.danyeoolgae.repository;

import com.danyeoolgae.entity.RefreshToken;

import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {
    Optional<RefreshToken> findByTokenHash(String tokenHash);
    /** 동시에 두 번 와도 한 번만 1을 돌려준다. */
    @Modifying
    @Query("update RefreshToken t set t.revoked = true, t.revokedAt = :now where t.id = :id and t.revoked = false")
    int revoke(Long id, LocalDateTime now);
    void deleteByUserId(Long userId);
}
