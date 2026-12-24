package com.danyeoolgae.repository;

import com.danyeoolgae.entity.ShareLink;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ShareLinkRepository extends JpaRepository<ShareLink, Long> {
    Optional<ShareLink> findByTokenHash(String tokenHash);
    @Modifying
    @Query("update ShareLink l set l.revokedAt = :now where l.revokedAt is null"
        + " and (l.reportId in (select r.id from ShareReport r where r.householdId = :hid)"
        + " or l.sessionId in (select s.id from Session s where s.householdId = :hid))")
    void revokeAll(@Param("hid") Long householdId, @Param("now") LocalDateTime now);

    List<ShareLink> findByReportIdOrderByIdDesc(Long reportId);
    List<ShareLink> findBySessionIdAndPetIdOrderByIdDesc(Long sessionId, Long petId);
}
