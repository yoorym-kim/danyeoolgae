package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.infra.storage.VideoStorage;
import com.danyeoolgae.repository.PetRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.repository.HouseholdMemberRepository;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/pets")
public class PetController {
    private static final Logger log = LoggerFactory.getLogger(PetController.class);
    static final int MAX_PHOTO_BYTES = 2 * 1024 * 1024;
    static final int PHOTO_TTL = 3600;
    static final String NAME = "[가-힣a-zA-Z0-9 ]+";
    static final String NAME_MESSAGE = "이름은 한글, 영문, 숫자와 띄어쓰기만 쓸 수 있습니다.";

    private final PetRepository pets;
    private final HouseholdMemberRepository members;
    private final VideoStorage storage;
    private final Clock clock;

    public PetController(PetRepository pets, HouseholdMemberRepository members, VideoStorage storage, Clock clock) {
        this.storage = storage;
        this.clock = clock;
        this.pets = pets;
        this.members = members;
    }

    public record CreatePetRequest(
        @NotBlank @Size(max = 20) @Pattern(regexp = NAME, message = NAME_MESSAGE) String name,
        @NotBlank @Pattern(regexp = "DOG", message = "현재는 강아지(DOG)만 지원합니다.") String species,
        @Size(max = 50) String breed,
        LocalDate birthDate,
        Integer ageYears,
        @DecimalMin("0.1") @DecimalMax("100") BigDecimal weightKg,
        Boolean neutered,
        @Schema(allowableValues = {"MALE", "FEMALE"}) @Pattern(regexp = "MALE|FEMALE", message = "성별은 MALE 또는 FEMALE이어야 합니다.") String sex) {}

    /** PATCH 본문. 보낸 필드만 setter가 불리므로, 안 보낸 것과 명시적 null을 구분한다. */
    public static class UpdatePetRequest {
        private final Set<String> sent = new HashSet<>();
        @Size(max = 20) private String name;
        @Size(max = 50) private String breed;
        private LocalDate birthDate;
        @DecimalMin("0.1") @DecimalMax("100") private BigDecimal weightKg;
        private Boolean neutered;
        @Schema(allowableValues = {"MALE", "FEMALE"}) @Pattern(regexp = "MALE|FEMALE", message = "성별은 MALE 또는 FEMALE이어야 합니다.") private String sex;

        public String getName() { return name; }
        public String getBreed() { return breed; }
        public LocalDate getBirthDate() { return birthDate; }
        public BigDecimal getWeightKg() { return weightKg; }
        public Boolean getNeutered() { return neutered; }
        public String getSex() { return sex; }
        public void setSex(String sex) { this.sex = sex; sent.add("sex"); }
        public void setName(String name) { this.name = name; sent.add("name"); }
        public void setBreed(String breed) { this.breed = breed; sent.add("breed"); }
        public void setBirthDate(LocalDate birthDate) { this.birthDate = birthDate; sent.add("birthDate"); }
        public void setWeightKg(BigDecimal weightKg) { this.weightKg = weightKg; sent.add("weightKg"); }
        public void setNeutered(Boolean neutered) { this.neutered = neutered; sent.add("neutered"); }

        boolean has(String field) { return sent.contains(field); }
    }

    public record PetProfile(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String species,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String breed,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) LocalDate birthDate,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer ageYears,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) BigDecimal weightKg,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Boolean neutered,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "사진 주소(1시간 유효)") String photoUrl,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "삭제한 아이. 지난 기록을 볼 때만 쓴다") boolean deleted,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, allowableValues = {"MALE", "FEMALE"}) String sex) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PetProfile> create(@AuthenticationPrincipal Long userId, @Valid @RequestBody CreatePetRequest r) {
        Pet p = pets.save(new Pet(householdId(userId), r.name(), r.species(), r.breed(), r.birthDate(),
            r.ageYears(), r.weightKg(), r.neutered(), r.sex()));
        return ApiResponse.ok(toProfile(p));
    }

    /** 기본은 지금 돌보는 아이만. 지난 기록에 이름·사진을 붙일 때는 includeDeleted=true로 삭제한 아이까지 받는다. */
    @GetMapping
    public ApiResponse<List<PetProfile>> list(@AuthenticationPrincipal Long userId,
                                              @RequestParam(defaultValue = "false") boolean includeDeleted) {
        Long hid = householdId(userId);
        return ApiResponse.ok((includeDeleted ? pets.findByHouseholdIdOrderByIdAsc(hid) : pets.findByHouseholdIdAndDeletedAtIsNullOrderByIdAsc(hid))
            .stream().map(this::toProfile).toList());
    }

    @GetMapping("/{id}")
    public ApiResponse<PetProfile> detail(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        return ApiResponse.ok(toProfile(find(userId, id)));
    }

    /** P003 보낸 필드만 바꾼다. 선택 값은 명시적 null이면 비운다. */
    @PatchMapping("/{id}")
    @Transactional
    public ApiResponse<PetProfile> update(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                         @Valid @RequestBody UpdatePetRequest r) {
        if (r.has("name") && (r.getName() == null || r.getName().isBlank())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "이름은 비울 수 없습니다.");
        }
        Pet p = find(userId, id);
        // 규칙이 생기기 전에 지은 이름은 바꾸지 않는 한 그대로 둔다
        if (r.has("name") && !r.getName().equals(p.getName()) && !r.getName().matches(NAME)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", NAME_MESSAGE);
        }
        p.update(r.has("name") ? r.getName() : p.getName(),
            r.has("breed") ? r.getBreed() : p.getBreed(),
            r.has("birthDate") ? r.getBirthDate() : p.getBirthDate(),
            r.has("weightKg") ? r.getWeightKg() : p.getWeightKg(),
            r.has("neutered") ? r.getNeutered() : p.getNeutered(),
            r.has("sex") ? r.getSex() : p.getSex());
        return ApiResponse.ok(toProfile(p));
    }

    /** P003 등록 정보만 내린다. 소유자만 할 수 있다. 지난 외출 기록·리포트는 남고, 이 아이로 새 기록은 만들 수 없다. */
    @DeleteMapping("/{id}")
    @Transactional
    public ApiResponse<Void> delete(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        boolean owner = members.findByUserId(userId).map(m -> "OWNER".equals(m.getRole())).orElse(false);
        if (!owner) throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "가구 소유자만 할 수 있습니다.");
        find(userId, id).delete(LocalDateTime.now(clock));
        return ApiResponse.ok(null);
    }

    /** P002 본문이 사진 파일 그대로다. 같은 주소에 다시 올리면 바뀐다. */
    @PutMapping(value = "/{id}/photo", consumes = {"image/jpeg", "image/png", "image/webp"})
    public ApiResponse<PetProfile> putPhoto(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                            @Parameter(hidden = true) HttpServletRequest request) throws IOException {
        Pet p = find(userId, id);
        byte[] bytes = request.getInputStream().readNBytes(MAX_PHOTO_BYTES + 1);
        if (bytes.length > MAX_PHOTO_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "사진은 최대 2MB까지 올릴 수 있습니다.");
        }
        String ext = imageType(bytes);
        if (ext == null) throw new ApiException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_TYPE", "jpg, png, webp 사진만 올릴 수 있습니다.");
        String old = p.getPhotoKey();
        String key = "pets/" + p.getId() + "/" + UUID.randomUUID() + "." + ext;
        storage.put(key, "jpg".equals(ext) ? "image/jpeg" : "image/" + ext, bytes);
        p.setPhotoKey(key);
        pets.save(p);
        removeFile(old);
        return ApiResponse.ok(toProfile(p));
    }

    @DeleteMapping("/{id}/photo")
    public ApiResponse<PetProfile> deletePhoto(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        Pet p = find(userId, id);
        String old = p.getPhotoKey();
        p.setPhotoKey(null);
        pets.save(p);
        removeFile(old);
        return ApiResponse.ok(toProfile(p));
    }

    /** 이전 파일을 못 지워도 사진 변경은 성공이다. */
    private void removeFile(String key) {
        if (key == null) return;
        try {
            storage.delete(key);
        } catch (RuntimeException e) {
            log.warn("이전 사진을 지우지 못했습니다: {}", key, e);
        }
    }

    /** 요청 헤더가 아니라 파일 앞부분으로 형식을 확인한다. 아니면 null. */
    private static String imageType(byte[] b) {
        if (b.length < 12) return null;
        String head = new String(b, 0, 12, StandardCharsets.ISO_8859_1);
        if (head.startsWith("\u00ff\u00d8\u00ff")) return "jpg";
        if (head.startsWith("\u0089PNG\r\n")) return "png";
        return head.startsWith("RIFF") && head.startsWith("WEBP", 8) ? "webp" : null;
    }

    private Pet find(Long userId, Long id) {
        return pets.findByIdAndHouseholdIdAndDeletedAtIsNull(id, householdId(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PET_NOT_FOUND", "반려동물을 찾을 수 없습니다."));
    }

    private PetProfile toProfile(Pet p) {
        // 예전에 요청으로 받던 임의 키가 남아 있어도 이 아이의 사진 폴더 밖은 서명하지 않는다
        String key = p.getPhotoKey();
        String url = key != null && key.startsWith("pets/" + p.getId() + "/") ? storage.presignGet(key, PHOTO_TTL) : null;
        return new PetProfile(p.getId(), p.getName(), p.getSpecies(), p.getBreed(), p.getBirthDate(),
            p.getAgeYears(), p.getWeightKg(), p.getNeutered(), url, p.isDeleted(), p.getSex());
    }

    private Long householdId(Long userId) {
        return members.findByUserId(userId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "가구를 찾을 수 없습니다."))
            .getHouseholdId();
    }
}
