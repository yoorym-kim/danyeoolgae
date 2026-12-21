package com.danyeoolgae.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "zones")
public class Zone {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sceneId;
    private String name;
    private String origin;
    private String polygonJson;

    protected Zone() {}

    public Zone(Long sceneId, String name, String origin, String polygonJson) {
        this.sceneId = sceneId;
        this.name = name;
        this.origin = origin;
        this.polygonJson = polygonJson;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getOrigin() { return origin; }
    public String getPolygonJson() { return polygonJson; }
}
