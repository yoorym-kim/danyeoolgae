package com.danyeoolgae.repository;

import com.danyeoolgae.entity.SessionCorrection;
import com.danyeoolgae.service.analysis.Corrections.Correction;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SessionCorrectionRepository extends JpaRepository<SessionCorrection, Long> {
    List<SessionCorrection> findBySessionIdAndPetIdOrderByStartSec(Long sessionId, Long petId);

    default List<Correction> of(Long sessionId, Long petId) {
        return findBySessionIdAndPetIdOrderByStartSec(sessionId, petId).stream().map(SessionCorrection::toCorrection).toList();
    }

    /** 같은 구간을 다시 넣기 전에 바로 지운다. */
    @Modifying
    @Query("delete from SessionCorrection c where c.sessionId = :sessionId and c.petId = :petId")
    void deleteBySessionIdAndPetId(@Param("sessionId") Long sessionId, @Param("petId") Long petId);
}
