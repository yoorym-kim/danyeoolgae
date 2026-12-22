package com.danyeoolgae.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "track_assignments")
public class TrackAssignment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sessionId;
    private Integer trackId;
    private Long petId;

    protected TrackAssignment() {}

    public TrackAssignment(Long sessionId, int trackId, Long petId) {
        this.sessionId = sessionId;
        this.trackId = trackId;
        this.petId = petId;
    }

    public Integer getTrackId() { return trackId; }
    public Long getPetId() { return petId; }
}
