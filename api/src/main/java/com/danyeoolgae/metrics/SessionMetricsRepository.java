package com.danyeoolgae.metrics;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SessionMetricsRepository extends JpaRepository<SessionMetrics, Long> {
    Optional<SessionMetrics> findBySessionId(Long sessionId);

    /** 기준선·비교용: 지표가 있는 이전 세션을 최신순으로. */
    List<SessionMetrics> findByPetIdAndSessionIdLessThanAndAnxietyIndexNotNullOrderBySessionIdDesc(Long petId, Long sessionId);
}
