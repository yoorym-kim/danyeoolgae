package com.danyeoolgae.session;

import jakarta.persistence.*;

@Entity
@Table(name = "session_pets")
public class SessionPet {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sessionId;
    private Long petId;

    protected SessionPet() {}

    public SessionPet(Long sessionId, Long petId) {
        this.sessionId = sessionId;
        this.petId = petId;
    }

    public Long getSessionId() { return sessionId; }
    public Long getPetId() { return petId; }
}
