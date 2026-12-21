package com.danyeoolgae.household;

import jakarta.persistence.*;

@Entity
@Table(name = "household_members")
public class HouseholdMember {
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
}
