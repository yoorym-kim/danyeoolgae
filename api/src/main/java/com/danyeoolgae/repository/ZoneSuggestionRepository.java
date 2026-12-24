package com.danyeoolgae.repository;

import com.danyeoolgae.entity.ZoneSuggestion;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ZoneSuggestionRepository extends JpaRepository<ZoneSuggestion, Long> {
    Optional<ZoneSuggestion> findByIdAndSceneId(Long id, Long sceneId);
}
