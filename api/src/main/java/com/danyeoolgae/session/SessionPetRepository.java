package com.danyeoolgae.session;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SessionPetRepository extends JpaRepository<SessionPet, Long> {
    List<SessionPet> findBySessionIdIn(List<Long> sessionIds);
}
