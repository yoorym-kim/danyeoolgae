package com.danyeoolgae.repository;

import com.danyeoolgae.entity.OutboxEvent;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {
    List<OutboxEvent> findTop50ByPublishedFalseOrderByIdAsc();
}
