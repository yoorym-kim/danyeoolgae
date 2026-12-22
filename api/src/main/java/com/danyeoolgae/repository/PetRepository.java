package com.danyeoolgae.repository;

import com.danyeoolgae.entity.Pet;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PetRepository extends JpaRepository<Pet, Long> {
    List<Pet> findByHouseholdIdOrderByIdAsc(Long householdId);
    boolean existsByHouseholdId(Long householdId);
    List<Pet> findByHouseholdIdAndDeletedAtIsNullOrderByIdAsc(Long householdId);
    /** 지난 기록을 볼 때만 쓴다(삭제한 아이 포함). 새로 쓰는 곳은 아래 메서드를 쓴다. */
    Optional<Pet> findByIdAndHouseholdId(Long id, Long householdId);
    Optional<Pet> findByIdAndHouseholdIdAndDeletedAtIsNull(Long id, Long householdId);
}
