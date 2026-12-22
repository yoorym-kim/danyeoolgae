package com.danyeoolgae.repository;

import com.danyeoolgae.entity.SessionPet;

import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionStatus;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SessionRepository extends JpaRepository<Session, Long> {
    Optional<Session> findByIdAndHouseholdId(Long id, Long householdId);

    /** 지정과 재계산이 겹치지 않도록 세션 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Session s where s.id = :id and s.householdId = :hid")
    Optional<Session> lock(@Param("id") Long id, @Param("hid") Long hid);

    @Query("select s from Session s where s.householdId = :hid"
        + " and (:status is null or s.status = :status)"
        + " and (:petId is null or exists (select 1 from SessionPet sp where sp.sessionId = s.id and sp.petId = :petId))"
        + " order by s.startedAt desc, s.id desc")
    Page<Session> search(@Param("hid") Long hid, @Param("status") SessionStatus status,
                         @Param("petId") Long petId, Pageable pageable);
}
