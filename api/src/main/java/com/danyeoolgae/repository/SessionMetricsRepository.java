package com.danyeoolgae.repository;

import com.danyeoolgae.entity.Session;

import com.danyeoolgae.entity.SessionMetrics;

import java.util.Collection;
import java.util.List;
import java.time.LocalDateTime;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SessionMetricsRepository extends JpaRepository<SessionMetrics, Long> {
    List<SessionMetrics> findBySessionId(Long sessionId);

    boolean existsBySessionIdAndPetId(Long sessionId, Long petId);

    @Modifying
    @Query("delete from SessionMetrics m where m.sessionId = :sessionId")
    void deleteBySessionId(@Param("sessionId") Long sessionId);

    List<SessionMetrics> findBySessionIdIn(Collection<Long> sessionIds);

    /** 기준선·비교용: 지표가 있는 이전 세션을 최신순으로. */
    List<SessionMetrics> findByPetIdAndSessionIdLessThanAndAnxietyIndexNotNullOrderBySessionIdDesc(Long petId, Long sessionId);

    /** 기간 안(세션 시작 시각 기준)에서 점수가 있는 세션의 지표와 시작 시각. */
    @Query("select m, s.startedAt from SessionMetrics m, Session s where m.sessionId = s.id and m.petId = :petId"
        + " and m.anxietyIndex is not null and s.startedAt >= :from and s.startedAt < :to order by s.startedAt")
    List<Object[]> scored(@Param("petId") Long petId, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
