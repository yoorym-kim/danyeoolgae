package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.repository.PetRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.repository.HouseholdMemberRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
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

    /** PATCH 본문. 보낸 필드만 setter가 불리므로, 안 보낸 것과 명시적 null을 구분한다. */
    public static class UpdatePetRequest {
        private final Set<String> sent = new HashSet<>();
        @Size(max = 20) private String name;
        @Size(max = 50) private String breed;
        private LocalDate birthDate;
        @DecimalMin("0.1") @DecimalMax("100") private BigDecimal weightKg;
        private Boolean neutered;

        public String getName() { return name; }
        public String getBreed() { return breed; }
        public LocalDate getBirthDate() { return birthDate; }
        public BigDecimal getWeightKg() { return weightKg; }
        public Boolean getNeutered() { return neutered; }
        public void setName(String name) { this.name = name; sent.add("name"); }
        public void setBreed(String breed) { this.breed = breed; sent.add("breed"); }
        public void setBirthDate(LocalDate birthDate) { this.birthDate = birthDate; sent.add("birthDate"); }
        public void setWeightKg(BigDecimal weightKg) { this.weightKg = weightKg; sent.add("weightKg"); }
        public void setNeutered(Boolean neutered) { this.neutered = neutered; sent.add("neutered"); }

        boolean has(String field) { return sent.contains(field); }
    }

    public record PetSummary(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId,
                             @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
                             @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String species) {}
    public record PetDetail(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String species,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String breed,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) LocalDate birthDate,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer ageYears,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) BigDecimal weightKg,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Boolean neutered,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String photoKey) {}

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
        return ApiResponse.ok(toDetail(find(userId, id)));
    }

    /** P003 보낸 필드만 바꾼다. 선택 값은 명시적 null이면 비운다. */
    @PatchMapping("/{id}")
    @Transactional
    public ApiResponse<PetDetail> update(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                         @Valid @RequestBody UpdatePetRequest r) {
        if (r.has("name") && (r.getName() == null || r.getName().isBlank())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "이름은 비울 수 없습니다.");
        }
        Pet p = find(userId, id);
        p.update(r.has("name") ? r.getName() : p.getName(),
            r.has("breed") ? r.getBreed() : p.getBreed(),
            r.has("birthDate") ? r.getBirthDate() : p.getBirthDate(),
            r.has("weightKg") ? r.getWeightKg() : p.getWeightKg(),
            r.has("neutered") ? r.getNeutered() : p.getNeutered());
        return ApiResponse.ok(toDetail(p));
    }

    private Pet find(Long userId, Long id) {
        return pets.findByIdAndHouseholdId(id, householdId(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PET_NOT_FOUND", "반려동물을 찾을 수 없습니다."));
    }

    private static PetDetail toDetail(Pet p) {
        return new PetDetail(p.getId(), p.getName(), p.getSpecies(), p.getBreed(), p.getBirthDate(),
            p.getAgeYears(), p.getWeightKg(), p.getNeutered(), p.getPhotoKey());
    }

    private Long householdId(Long userId) {
        return members.findByUserId(userId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "가구를 찾을 수 없습니다."))
            .getHouseholdId();
    }
}
