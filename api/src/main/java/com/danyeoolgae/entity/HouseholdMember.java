package com.danyeoolgae.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "household_members")
public class HouseholdMember {
    public static final String OWNER = "OWNER", MEMBER = "MEMBER";

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long householdId;
    private Long userId;
    private String role;

    protected HouseholdMember() {}

    public HouseholdMember(Long householdId, Long userId, String role) {
        this.householdId = householdId;
        this.userId = userId;
        this.role = role;
    }

    public Long getHouseholdId() { return householdId; }
    public Long getUserId() { return userId; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public boolean isOwner() { return OWNER.equals(role); }
    public void moveTo(Long householdId, String role) {
        this.householdId = householdId;
        this.role = role;
    }
}
