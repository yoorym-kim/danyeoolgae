package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** Z001 화면 한 장에서 구역을 찾아 달라는 요청과 그 결과. */
@Entity
@Table(name = "zone_suggestions")
public class ZoneSuggestion {
    public enum Status { PENDING, DONE, FAILED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sceneId;
    private String imageKey;
    @Enumerated(EnumType.STRING)
    private Status status;
    private String zonesJson;
    private LocalDateTime createdAt;

    protected ZoneSuggestion() {}

    public ZoneSuggestion(Long sceneId, String imageKey, LocalDateTime createdAt) {
        this.sceneId = sceneId;
        this.imageKey = imageKey;
        this.status = Status.PENDING;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public Long getSceneId() { return sceneId; }
    public String getImageKey() { return imageKey; }
    public Status getStatus() { return status; }
    /** 찾은 구역. 끝나기 전이거나 실패했으면 null. */
    public String getZonesJson() { return zonesJson; }

    public void done(String zonesJson) {
        this.status = Status.DONE;
        this.zonesJson = zonesJson;
    }

    public void fail() { this.status = Status.FAILED; }
}
