package com.danyeoolgae.repository;

import com.danyeoolgae.entity.Scene;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SceneRepository extends JpaRepository<Scene, Long> {
    List<Scene> findByHouseholdIdOrderByIdAsc(Long householdId);
    Optional<Scene> findByIdAndHouseholdId(Long id, Long householdId);

    boolean existsByHouseholdId(Long householdId);
}
