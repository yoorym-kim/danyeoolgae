package com.danyeoolgae.repository;

import com.danyeoolgae.entity.HouseholdInvite;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface HouseholdInviteRepository extends JpaRepository<HouseholdInvite, Long> {
    Optional<HouseholdInvite> findByTokenHash(String tokenHash);

    /** 두 사람이 동시에 수락해도 한 사람만 1을 받는다. */
    @Modifying
    @Query("delete from HouseholdInvite i where i.id = :id")
    int use(@Param("id") Long id);

    @Modifying
    @Query("delete from HouseholdInvite i where i.householdId = :householdId")
    void deleteByHouseholdId(@Param("householdId") Long householdId);
}
