package com.danyeoolgae.repository;

import com.danyeoolgae.entity.TrackAssignment;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TrackAssignmentRepository extends JpaRepository<TrackAssignment, Long> {
    List<TrackAssignment> findBySessionId(Long sessionId);

    /** 같은 키를 다시 넣기 전에 바로 지운다. */
    @Modifying
    @Query("delete from TrackAssignment a where a.sessionId = :sessionId")
    void deleteBySessionId(@Param("sessionId") Long sessionId);
}
