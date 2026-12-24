package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "pets")
public class Pet {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long householdId;
    private String name;
    private String species;
    private String breed;
    private String sex;
    private LocalDate birthDate;
    private Integer ageYears;
    private BigDecimal weightKg;
    private Boolean neutered;
    private String photoKey;
    private LocalDateTime createdAt;
    private LocalDateTime deletedAt;
    private int ruleSuccess = 3;   // 제안값. 전문가 확인 후 확정
    private int ruleIncreaseMinutes = 5;
    private LocalDateTime ruleUpdatedAt;

    protected Pet() {}

    public Pet(Long householdId, String name, String species, String breed, LocalDate birthDate,
               Integer ageYears, BigDecimal weightKg, Boolean neutered, String sex) {
        this.sex = sex;
        this.householdId = householdId;
        this.name = name;
        this.species = species;
        this.breed = breed;
        this.birthDate = birthDate;
        this.ageYears = ageYears;
        this.weightKg = scaled(weightKg);
        this.neutered = neutered;
        this.createdAt = LocalDateTime.now();
    }

    public void update(String name, String breed, LocalDate birthDate, BigDecimal weightKg, Boolean neutered, String sex) {
        this.sex = sex;
        this.name = name;
        this.breed = breed;
        this.birthDate = birthDate;
        this.weightKg = scaled(weightKg);
        this.neutered = neutered;
    }

    /** 컬럼(NUMERIC(5,2))과 같은 자리수로 맞춰, 저장한 응답과 이후 조회가 같게 한다. */
    private static BigDecimal scaled(BigDecimal kg) { return kg == null ? null : kg.setScale(2, RoundingMode.HALF_UP); }

    public Long getId() { return id; }
    public Long getHouseholdId() { return householdId; }
    public String getName() { return name; }
    public String getSpecies() { return species; }
    public String getBreed() { return breed; }
    /** MALE, FEMALE. 입력하지 않았으면 null */
    public String getSex() { return sex; }
    public LocalDate getBirthDate() { return birthDate; }
    public Integer getAgeYears() { return ageYears; }
    public BigDecimal getWeightKg() { return weightKg; }
    public Boolean getNeutered() { return neutered; }
    public String getPhotoKey() { return photoKey; }
    public void setPhotoKey(String photoKey) { this.photoKey = photoKey; }
    public boolean isDeleted() { return deletedAt != null; }
    public void delete(LocalDateTime now) { this.deletedAt = now; }
    /** R007 안정이 몇 번 이어지면 외출을 몇 분 늘릴지. */
    public int getRuleSuccess() { return ruleSuccess; }
    public int getRuleIncreaseMinutes() { return ruleIncreaseMinutes; }
    public LocalDateTime getRuleUpdatedAt() { return ruleUpdatedAt; }
    public void changeRule(int success, int increaseMinutes, LocalDateTime now) {
        this.ruleSuccess = success;
        this.ruleIncreaseMinutes = increaseMinutes;
        this.ruleUpdatedAt = now;
    }
}
