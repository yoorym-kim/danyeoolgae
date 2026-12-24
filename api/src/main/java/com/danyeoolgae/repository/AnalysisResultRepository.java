package com.danyeoolgae.repository;

import com.danyeoolgae.entity.AnalysisResult;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AnalysisResultRepository extends JpaRepository<AnalysisResult, Long> {
    List<AnalysisResult> findBySessionId(Long sessionId);
    List<AnalysisResult> findBySessionIdIn(java.util.Collection<Long> sessionIds);
    boolean existsByIdempotencyKey(String idempotencyKey);
    boolean existsBySessionId(Long sessionId);
    @Modifying
    @Query("delete from AnalysisResult r where r.sessionId = :sessionId")
    void deleteBySessionId(@Param("sessionId") Long sessionId);
}
