package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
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
    private LocalDate birthDate;
    private Integer ageYears;
    private BigDecimal weightKg;
    private Boolean neutered;
    private String photoKey;
    private LocalDateTime createdAt;

    protected Pet() {}

    public Pet(Long householdId, String name, String species, String breed, LocalDate birthDate,
               Integer ageYears, BigDecimal weightKg, Boolean neutered, String photoKey) {
        this.householdId = householdId;
        this.name = name;
        this.species = species;
        this.breed = breed;
        this.birthDate = birthDate;
        this.ageYears = ageYears;
        this.weightKg = weightKg;
        this.neutered = neutered;
        this.photoKey = photoKey;
        this.createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public Long getHouseholdId() { return householdId; }
    public String getName() { return name; }
    public String getSpecies() { return species; }
    public String getBreed() { return breed; }
    public LocalDate getBirthDate() { return birthDate; }
    public Integer getAgeYears() { return ageYears; }
    public BigDecimal getWeightKg() { return weightKg; }
    public Boolean getNeutered() { return neutered; }
    public String getPhotoKey() { return photoKey; }
}
