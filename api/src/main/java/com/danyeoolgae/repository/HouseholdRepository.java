package com.danyeoolgae.repository;

import com.danyeoolgae.entity.Household;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface HouseholdRepository extends JpaRepository<Household, Long> {
    /** 구성원을 바꾸는 동안 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from Household h where h.id = :id and h.deletedAt is null")
    Optional<Household> lock(@Param("id") Long id);
}
