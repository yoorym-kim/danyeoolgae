package com.danyeoolgae.repository;

import com.danyeoolgae.entity.ShareReport;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ShareReportRepository extends JpaRepository<ShareReport, Long> {
    Optional<ShareReport> findByIdAndHouseholdId(Long id, Long householdId);
    Page<ShareReport> findByPetIdAndHouseholdIdOrderByIdDesc(Long petId, Long householdId, Pageable pageable);

    @Modifying
    @Transactional
    @Query("update ShareReport r set r.summary = :text where r.id = :id")
    void saveSummary(@Param("id") Long id, @Param("text") String text);
}
