package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "household_invites")
public class HouseholdInvite {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long householdId;
    private Long createdBy;
    private String tokenHash;
    private LocalDateTime expiresAt;

    protected HouseholdInvite() {}

    public HouseholdInvite(Long householdId, Long createdBy, String tokenHash, LocalDateTime expiresAt) {
        this.householdId = householdId;
        this.createdBy = createdBy;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    public Long getId() { return id; }
    public Long getHouseholdId() { return householdId; }
    public Long getCreatedBy() { return createdBy; }
    /** UTC */
    public LocalDateTime getExpiresAt() { return expiresAt; }
}
