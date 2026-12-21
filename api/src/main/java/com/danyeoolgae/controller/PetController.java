package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.repository.PetRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.repository.HouseholdMemberRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/pets")
public class PetController {
    private final PetRepository pets;
    private final HouseholdMemberRepository members;

    public PetController(PetRepository pets, HouseholdMemberRepository members) {
        this.pets = pets;
        this.members = members;
    }

    public record CreatePetRequest(
        @NotBlank @Size(max = 20) String name,
        @NotBlank @Pattern(regexp = "DOG", message = "현재는 강아지(DOG)만 지원합니다.") String species,
        @Size(max = 50) String breed,
        LocalDate birthDate,
        Integer ageYears,
        @DecimalMin("0.1") @DecimalMax("100") BigDecimal weightKg,
        Boolean neutered,
        @Size(max = 255) String photoKey) {}

    public record PetSummary(Long petId, String name, String species) {}
    public record PetDetail(Long petId, String name, String species, String breed, LocalDate birthDate,
                            Integer ageYears, BigDecimal weightKg, Boolean neutered, String photoKey) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PetSummary> create(@AuthenticationPrincipal Long userId, @Valid @RequestBody CreatePetRequest r) {
        Pet p = pets.save(new Pet(householdId(userId), r.name(), r.species(), r.breed(), r.birthDate(),
            r.ageYears(), r.weightKg(), r.neutered(), r.photoKey()));
        return ApiResponse.ok(new PetSummary(p.getId(), p.getName(), p.getSpecies()));
    }

    @GetMapping
    public ApiResponse<List<PetSummary>> list(@AuthenticationPrincipal Long userId) {
        return ApiResponse.ok(pets.findByHouseholdIdOrderByIdAsc(householdId(userId)).stream()
            .map(p -> new PetSummary(p.getId(), p.getName(), p.getSpecies())).toList());
    }

    @GetMapping("/{id}")
    public ApiResponse<PetDetail> detail(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        Pet p = pets.findByIdAndHouseholdId(id, householdId(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PET_NOT_FOUND", "반려동물을 찾을 수 없습니다."));
        return ApiResponse.ok(new PetDetail(p.getId(), p.getName(), p.getSpecies(), p.getBreed(), p.getBirthDate(),
            p.getAgeYears(), p.getWeightKg(), p.getNeutered(), p.getPhotoKey()));
    }

    private Long householdId(Long userId) {
        return members.findByUserId(userId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "가구를 찾을 수 없습니다."))
            .getHouseholdId();
    }
}
