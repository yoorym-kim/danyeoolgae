package com.danyeoolgae.repository;

import com.danyeoolgae.entity.AnalysisResult;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AnalysisResultRepository extends JpaRepository<AnalysisResult, Long> {
    List<AnalysisResult> findBySessionId(Long sessionId);
    List<AnalysisResult> findBySessionIdIn(java.util.Collection<Long> sessionIds);
    boolean existsByIdempotencyKey(String idempotencyKey);
}
