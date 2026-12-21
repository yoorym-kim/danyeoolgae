package com.danyeoolgae.pet;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PetRepository extends JpaRepository<Pet, Long> {
    List<Pet> findByHouseholdIdOrderByIdAsc(Long householdId);
    Optional<Pet> findByIdAndHouseholdId(Long id, Long householdId);
}
