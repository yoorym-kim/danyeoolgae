package com.danyeoolgae.repository;

import com.danyeoolgae.entity.SessionPet;

import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionStatus;

import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SessionRepository extends JpaRepository<Session, Long> {
    String SCORE = "(select max(x.anxietyIndex) from SessionMetrics x where x.sessionId = s.id and (:petId is null or x.petId = :petId))";

    Optional<Session> findByIdAndHouseholdId(Long id, Long householdId);

    /** 지정과 재계산이 겹치지 않도록 세션 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Session s where s.id = :id and s.householdId = :hid")
    Optional<Session> lock(@Param("id") Long id, @Param("hid") Long hid);

    /** 이 사이에 분석이 끝난 외출의 수를 가구마다. {가구, 수} */
    @Query("select s.householdId, count(s) from Session s where s.analyzedAt >= :from and s.analyzedAt < :to group by s.householdId")
    java.util.List<Object[]> countAnalyzed(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 업로드를 시작하지 않았거나 취소한 세션은 빼고 보여 준다. 길이로 거르면 분석이 끝나 길이를 아는 기록만 남는다.
     * 불안지수로 세울 때 여러 마리가 나온 외출은 고른 아이의 점수를, 고르지 않았으면 가장 높은 점수를 쓴다. 점수가 없는 기록은 맨 뒤에 둔다. */
    @Query("select s from Session s where s.householdId = :hid"
        + " and not (s.status = com.danyeoolgae.entity.SessionStatus.PLANNED and s.uploadId is null)"
        + " and (:status is null or s.status = :status)"
        + " and (:petId is null or exists (select 1 from SessionPet sp where sp.sessionId = s.id and sp.petId = :petId))"
        + " and s.startedAt >= :from and s.startedAt < :to"
        + " and (:anyLength = true or exists (select 1 from SessionMetrics m where m.sessionId = s.id and m.durationSec >= :minSec and m.durationSec < :maxSec))"
        + " order by case when :sort = 'OLDEST' then s.startedAt end asc nulls last,"
        + " case when :sort = 'ANXIETY_HIGH' then " + SCORE + " end desc nulls last,"
        + " case when :sort = 'ANXIETY_LOW' then " + SCORE + " end asc nulls last,"
        + " s.startedAt desc, s.id desc")
    Page<Session> search(@Param("hid") Long hid, @Param("status") SessionStatus status,
                         @Param("petId") Long petId, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                         @Param("anyLength") boolean anyLength, @Param("minSec") int minSec, @Param("maxSec") int maxSec,
                         @Param("sort") String sort,
                         Pageable pageable);
}
