package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 공유용 리포트. 만든 시점의 추세를 스냅샷으로 저장해, 나중에 데이터가 바뀌어도 공유 내용이 흔들리지 않는다. */
@Entity
@Table(name = "share_reports")
public class ShareReport {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long householdId;
    private Long petId;
    private LocalDate fromDate;
    private LocalDate toDate;
    private Integer sessionCount;
    @Column(columnDefinition = "TEXT")
    private String trendJson;
    private String summary;
    private LocalDateTime createdAt;

    protected ShareReport() {}

    public ShareReport(Long householdId, Long petId, LocalDate fromDate, LocalDate toDate, int sessionCount, String trendJson) {
        this.householdId = householdId;
        this.petId = petId;
        this.fromDate = fromDate;
        this.toDate = toDate;
        this.sessionCount = sessionCount;
        this.trendJson = trendJson;
        this.createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public Long getHouseholdId() { return householdId; }
    public Long getPetId() { return petId; }
    public LocalDate getFromDate() { return fromDate; }
    public LocalDate getToDate() { return toDate; }
    public Integer getSessionCount() { return sessionCount; }
    public String getSummary() { return summary; }
    public String getTrendJson() { return trendJson; }
}
