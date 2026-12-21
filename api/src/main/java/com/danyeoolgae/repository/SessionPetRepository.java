package com.danyeoolgae.repository;

import com.danyeoolgae.entity.SessionPet;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SessionPetRepository extends JpaRepository<SessionPet, Long> {
    List<SessionPet> findBySessionIdIn(List<Long> sessionIds);
}
