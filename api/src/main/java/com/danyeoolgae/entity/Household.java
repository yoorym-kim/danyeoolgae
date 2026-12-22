package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "households")
public class Household {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String name;
    private LocalDateTime createdAt;
    private LocalDateTime deletedAt;

    protected Household() {}

    public Household(String name) {
        this.name = name;
        this.createdAt = LocalDateTime.now();
    }

    public boolean isDeleted() { return deletedAt != null; }
    public void delete(LocalDateTime now) { this.deletedAt = now; }
    public Long getId() { return id; }
    public String getName() { return name; }
}
