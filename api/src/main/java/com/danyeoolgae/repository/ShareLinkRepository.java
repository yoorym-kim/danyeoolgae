package com.danyeoolgae.repository;

import com.danyeoolgae.entity.ShareLink;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ShareLinkRepository extends JpaRepository<ShareLink, Long> {
    Optional<ShareLink> findByTokenHash(String tokenHash);
    List<ShareLink> findByReportIdOrderByIdDesc(Long reportId);
}
