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
import org.springframework.transaction.annotation.Transactional;

public interface SessionMetricsRepository extends JpaRepository<SessionMetrics, Long> {
    List<SessionMetrics> findBySessionId(Long sessionId);

    boolean existsBySessionIdAndPetId(Long sessionId, Long petId);

    @Modifying
    @Query("delete from SessionMetrics m where m.sessionId = :sessionId")
    void deleteBySessionId(@Param("sessionId") Long sessionId);

    @Modifying
    @Query("delete from SessionMetrics m where m.sessionId = :sessionId and m.petId = :petId")
    void deleteBySessionIdAndPetId(@Param("sessionId") Long sessionId, @Param("petId") Long petId);

    /** 문장을 만드는 사이에 다시 지정해 지표가 사라졌으면 아무것도 바꾸지 않는다. */
    @Modifying
    @Transactional
    @Query("update SessionMetrics m set m.narrative = :text where m.id = :id")
    void saveNarrative(@Param("id") Long id, @Param("text") String text);

    List<SessionMetrics> findBySessionIdIn(Collection<Long> sessionIds);

    /**
     * 기준선·비교·연속 안정용: 이 외출보다 먼저 시작한(같은 시각이면 id가 작은) 외출의 지표를 최신순으로.
     * 올린 순서가 아니라 시작 시각 기준이다.
     */
    @Query("select m from SessionMetrics m, Session s where m.sessionId = s.id and m.petId = :petId and m.anxietyIndex is not null"
        + " and (s.startedAt < :startedAt or (s.startedAt = :startedAt and s.id < :sessionId))"
        + " order by s.startedAt desc, s.id desc")
    List<SessionMetrics> earlier(@Param("petId") Long petId, @Param("startedAt") LocalDateTime startedAt, @Param("sessionId") Long sessionId);

    /** 점수가 있는 앞선 외출이 min개가 안 되는지와 저장된 '학습 중' 표시가 다른 기록이 있는 아이. */
    @Query("select distinct m.petId from SessionMetrics m, Session s where m.sessionId = s.id and m.anxietyIndex is not null and m.habitJson is null and m.learning <>"
        + " (case when (select count(p) from SessionMetrics p, Session ps where p.sessionId = ps.id and p.petId = m.petId and p.anxietyIndex is not null"
        + " and (ps.startedAt < s.startedAt or (ps.startedAt = s.startedAt and ps.id < s.id))) < :min then true else false end)")
    List<Long> petsWithWrongLearning(@Param("min") long min);

    /** 습관 값이 있는(고양이) 외출의 지표를 오래된 순으로. 점수를 매기지 못한 기록도 평소를 아는 데 쓴다. */
    @Query("select m from SessionMetrics m, Session s where m.sessionId = s.id and m.petId = :petId and m.habitJson is not null"
        + " order by s.startedAt, s.id")
    List<SessionMetrics> withHabits(@Param("petId") Long petId);

    /** 이 시각부터 시작한 외출의 지표를 오래된 순으로. */
    @Query("select m from SessionMetrics m, Session s where m.sessionId = s.id and m.petId = :petId and m.anxietyIndex is not null"
        + " and s.startedAt >= :from order by s.startedAt, s.id")
    List<SessionMetrics> scoredFrom(@Param("petId") Long petId, @Param("from") LocalDateTime from);

    /** 이 시각 전에 시작한 외출의 지표를 최신순으로. */
    @Query("select m from SessionMetrics m, Session s where m.sessionId = s.id and m.petId = :petId and m.anxietyIndex is not null"
        + " and s.startedAt < :from order by s.startedAt desc, s.id desc")
    List<SessionMetrics> earlierThan(@Param("petId") Long petId, @Param("from") LocalDateTime from);

    @Query("select count(m) from SessionMetrics m, Session s where m.sessionId = s.id and m.petId = :petId and m.anxietyIndex is not null"
        + " and s.id <> :sessionId and s.startedAt between :from and :to")
    long countBetween(@Param("petId") Long petId, @Param("sessionId") Long sessionId, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 기간 안(세션 시작 시각 기준)에서 점수가 있는 세션의 지표와 시작 시각. */
    @Query("select m, s.startedAt from SessionMetrics m, Session s where m.sessionId = s.id and m.petId = :petId"
        + " and m.anxietyIndex is not null and s.startedAt >= :from and s.startedAt < :to order by s.startedAt")
    List<Object[]> scored(@Param("petId") Long petId, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 점수가 있는 기록을 최신순으로 limit개까지. */
    @Query("select m from SessionMetrics m, Session s where m.sessionId = s.id and m.petId = :petId and m.anxietyIndex is not null"
        + " order by s.startedAt desc, s.id desc")
    List<SessionMetrics> latest(@Param("petId") Long petId, org.springframework.data.domain.Limit limit);
}
