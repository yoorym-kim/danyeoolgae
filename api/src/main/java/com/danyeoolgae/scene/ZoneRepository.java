package com.danyeoolgae.scene;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ZoneRepository extends JpaRepository<Zone, Long> {
    List<Zone> findBySceneIdOrderByIdAsc(Long sceneId);
    long countBySceneId(Long sceneId);
    void deleteBySceneId(Long sceneId);
}
