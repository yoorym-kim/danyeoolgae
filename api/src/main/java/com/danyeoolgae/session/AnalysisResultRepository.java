package com.danyeoolgae.session;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AnalysisResultRepository extends JpaRepository<AnalysisResult, Long> {
    boolean existsByIdempotencyKey(String idempotencyKey);
}
