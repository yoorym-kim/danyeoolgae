package com.danyeoolgae.entity;

import com.danyeoolgae.service.analysis.Corrections.Actual;
import com.danyeoolgae.service.analysis.Corrections.Correction;
import jakarta.persistence.*;

/** R009 보호자가 고친 구간 하나. 한 아이의 구간은 서로 겹치지 않는다. */
@Entity
@Table(name = "session_corrections")
public class SessionCorrection {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sessionId;
    private Long petId;
    private Integer startSec;
    private Integer endSec;
    @Enumerated(EnumType.STRING)
    private Actual actual;

    protected SessionCorrection() {}

    public SessionCorrection(Long sessionId, Long petId, Correction c) {
        this.sessionId = sessionId;
        this.petId = petId;
        this.startSec = c.startSec();
        this.endSec = c.endSec();
        this.actual = c.actual();
    }

    public Correction toCorrection() { return new Correction(startSec, endSec, actual); }
}
