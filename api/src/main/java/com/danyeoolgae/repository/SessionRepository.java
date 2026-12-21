package com.danyeoolgae.repository;

import com.danyeoolgae.entity.SessionPet;

import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionStatus;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SessionRepository extends JpaRepository<Session, Long> {
    Optional<Session> findByIdAndHouseholdId(Long id, Long householdId);

    @Query("select s from Session s where s.householdId = :hid"
        + " and (:status is null or s.status = :status)"
        + " and (:petId is null or exists (select 1 from SessionPet sp where sp.sessionId = s.id and sp.petId = :petId))"
        + " order by s.id desc")
    Page<Session> search(@Param("hid") Long hid, @Param("status") SessionStatus status,
                         @Param("petId") Long petId, Pageable pageable);
}
