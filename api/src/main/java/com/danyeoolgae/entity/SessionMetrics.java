package com.danyeoolgae.entity;

import com.danyeoolgae.service.analysis.Features;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "session_metrics")
public class SessionMetrics {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sessionId;
    private Long petId;
    private Integer durationSec;
    private Integer calmAfterSec;
    private Integer anxietyOnsetSec;
    private Double doorZoneRatio;
    private Double pacingScore;
    private Integer anxietyIndex;
    private String grade;
    private boolean learning;
    private String baselineJson;
    private String zoneStayJson;
    private Integer visibleSec;
    private String narrative;
    private String habitJson;
    private LocalDateTime createdAt;

    protected SessionMetrics() {}

    public SessionMetrics(Long sessionId, Long petId, Features f, int visibleSec, Integer anxietyIndex, String grade,
                          boolean learning, String baselineJson, String zoneStayJson) {
        this.sessionId = sessionId;
        this.petId = petId;
        this.durationSec = f.durationSec();
        this.visibleSec = visibleSec;
        this.calmAfterSec = f.calmAfterSec();
        this.anxietyOnsetSec = f.anxietyOnsetSec();
        this.doorZoneRatio = f.doorZoneRatio();
        this.pacingScore = f.pacingScore();
        this.anxietyIndex = anxietyIndex;
        this.grade = grade;
        this.learning = learning;
        this.baselineJson = baselineJson;
        this.zoneStayJson = zoneStayJson;
        this.createdAt = LocalDateTime.now();
    }

    /** 고양이의 기록. 점수는 앞선 기록과 비교해 {@link #rescore}로 매긴다. */
    public SessionMetrics withHabits(String habitJson) {
        this.habitJson = habitJson;
        return this;
    }

    /** 외출의 순서나 앞선 기록이 바뀌어 다시 매긴 점수. 점수가 달라지면 그 점수로 쓴 설명은 버리고 true를 돌려준다. */
    public boolean rescore(Integer anxietyIndex, String grade, boolean learning, String baselineJson) {
        boolean changed = !java.util.Objects.equals(anxietyIndex, this.anxietyIndex) || !grade.equals(this.grade) || learning != this.learning;
        if (changed) this.narrative = null;
        this.anxietyIndex = anxietyIndex;
        this.grade = grade;
        this.learning = learning;
        this.baselineJson = baselineJson;
        return changed;
    }

    public void forgetNarrative() { this.narrative = null; }

    public Long getId() { return id; }
    /** 쉬운 문장으로 옮긴 설명. 만들기 전에는 null. */
    public String getNarrative() { return narrative; }
    /** 고양이의 습관 값. 강아지와 잴 수 없던 기록은 null. */
    public String getHabitJson() { return habitJson; }
    public Long getSessionId() { return sessionId; }
    public Long getPetId() { return petId; }
    public Integer getDurationSec() { return durationSec; }
    /** 화면에 보인 시간(초). 예전 기록은 null. */
    public Integer getVisibleSec() { return visibleSec; }
    public Integer getCalmAfterSec() { return calmAfterSec; }
    public Integer getAnxietyOnsetSec() { return anxietyOnsetSec; }
    public Double getDoorZoneRatio() { return doorZoneRatio; }
    public Double getPacingScore() { return pacingScore; }
    public Integer getAnxietyIndex() { return anxietyIndex; }
    public String getGrade() { return grade; }
    public boolean isLearning() { return learning; }
    public String getBaselineJson() { return baselineJson; }
    public String getZoneStayJson() { return zoneStayJson; }

    public Features toFeatures(java.util.Map<String, Integer> zoneStay) {
        return new Features(durationSec, calmAfterSec, anxietyOnsetSec, doorZoneRatio, pacingScore, zoneStay);
    }
}
