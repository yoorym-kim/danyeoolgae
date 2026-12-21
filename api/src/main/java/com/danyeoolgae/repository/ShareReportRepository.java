package com.danyeoolgae.repository;

import com.danyeoolgae.entity.ShareReport;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ShareReportRepository extends JpaRepository<ShareReport, Long> {
    Optional<ShareReport> findByIdAndHouseholdId(Long id, Long householdId);
    Page<ShareReport> findByPetIdAndHouseholdIdOrderByIdDesc(Long petId, Long householdId, Pageable pageable);
}
