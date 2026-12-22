package com.danyeoolgae.controller;

import com.danyeoolgae.entity.ShareLink;
import com.danyeoolgae.entity.ShareReport;
import com.danyeoolgae.repository.ShareLinkRepository;
import com.danyeoolgae.repository.ShareReportRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.repository.HouseholdMemberRepository;
import com.danyeoolgae.service.ProgressService;
import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.repository.PetRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * 전문가 공유: 리포트 생성(E001), 만료형 링크 발급(E002), 링크 목록·폐기(E003), 로그인 없는 열람(E002).
 * 토큰 원문은 발급 응답에서 한 번만 보여 주고 서버에는 SHA-256 해시만 저장한다.
 */
@RestController
@RequestMapping("/api/v1")
public class ShareController {
    static final int MAX_RANGE_DAYS = 84; // 12주
    static final String DISCLAIMER = "기록과 참고 자료이며 전문가 상담을 권고합니다";

    private final ShareReportRepository reports;
    private final ShareLinkRepository links;
    private final PetRepository pets;
    private final ProgressService progress;
    private final CurrentHousehold household;
    private final HouseholdMemberRepository members;
    private final ObjectMapper om;
    private final String publicUrl;
    private final SecureRandom random = new SecureRandom();

    public ShareController(ShareReportRepository reports, ShareLinkRepository links, PetRepository pets,
                           ProgressService progress, CurrentHousehold household, HouseholdMemberRepository members,
                           ObjectMapper om, @Value("${app.public-url}") String publicUrl) {
        this.reports = reports;
        this.links = links;
        this.pets = pets;
        this.progress = progress;
        this.household = household;
        this.members = members;
        this.om = om;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    public record CreateReport(@NotNull LocalDate fromDate, @NotNull LocalDate toDate, List<Long> clipIds) {}
    public record CreateLink(@NotNull @Min(1) @Max(30) Integer expiresInDays,
                             @NotBlank @Pattern(regexp = "SUMMARY|SUMMARY_WITH_CLIPS") String scope) {}

    /** 링크 시각은 저장·비교·응답 모두 UTC. 다른 화면 시각(한국 시각)과 다르다. */
    static final String UTC = "UTC 기준, 시간대 없음";

    public record ReportCreated(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long reportId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"READY"}) String status, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sessionCount) {}
    public record ReportListItem(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long reportId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate fromDate, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate toDate, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sessionCount) {}
    public record ReportList(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReportListItem> items, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int page, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long totalElements) {}
    public record TrendReport(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long reportId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate fromDate, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate toDate,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sessionCount, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ProgressService.ProgressPoint> trend, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Object> clips,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String disclaimer) {}
    public record ShareLinkCreated(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long linkId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String url,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "만료 시각. " + UTC) LocalDateTime expiresAt) {}
    public record ShareLinkItem(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long linkId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"SUMMARY", "SUMMARY_WITH_CLIPS"}) String scope,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "만료 시각. " + UTC) LocalDateTime expiresAt,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "폐기 시각. " + UTC) LocalDateTime revokedAt,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int accessCount,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "마지막 열람 시각. " + UTC) LocalDateTime lastAccessedAt) {}
    public record SharedPet(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"DOG"}) String species) {}
    public record Period(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate from, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate to) {}
    /** 로그인 없이 보는 응답. 반려동물·가구·사용자 식별자를 넣지 않는다. */
    public record SharedView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) SharedPet pet, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Period period, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ProgressService.ProgressPoint> trend,
                             @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Object> clips, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String disclaimer) {}

    @PostMapping("/pets/{petId}/reports")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public ApiResponse<ReportCreated> createReport(@AuthenticationPrincipal Long userId, @PathVariable Long petId,
                                                         @Valid @RequestBody CreateReport r) {
        Long hid = household.idOf(userId);
        petOf(petId, hid);
        if (r.toDate().isBefore(r.fromDate()) || ChronoUnit.DAYS.between(r.fromDate(), r.toDate()) > MAX_RANGE_DAYS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RANGE", "기간은 최대 12주입니다.");
        }
        List<ProgressService.ProgressPoint> trend = progress.points(petId, r.fromDate(), r.toDate(), true);
        int count = trend.stream().mapToInt(ProgressService.ProgressPoint::sessions).sum();
        if (count == 0) throw new ApiException(HttpStatus.CONFLICT, "NO_ANALYZED_SESSION", "기간 안에 분석된 세션이 없습니다.");
        try {
            ShareReport s = reports.save(new ShareReport(hid, petId, r.fromDate(), r.toDate(), count, om.writeValueAsString(trend)));
            return ApiResponse.ok(new ReportCreated(s.getId(), "READY", count));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @GetMapping("/pets/{petId}/reports")
    public ApiResponse<ReportList> listReports(@AuthenticationPrincipal Long userId, @PathVariable Long petId,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        Long hid = household.idOf(userId);
        petOf(petId, hid);
        Page<ShareReport> p = reports.findByPetIdAndHouseholdIdOrderByIdDesc(petId, hid,
            PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)));
        return ApiResponse.ok(new ReportList(p.getContent().stream()
            .map(x -> new ReportListItem(x.getId(), x.getFromDate(), x.getToDate(), x.getSessionCount())).toList(),
            p.getNumber(), p.getTotalElements()));
    }

    @GetMapping("/reports/{id}")
    public ApiResponse<TrendReport> report(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        ShareReport s = reportOf(id, household.idOf(userId));
        return ApiResponse.ok(new TrendReport(s.getId(), s.getPetId(), s.getFromDate(), s.getToDate(), s.getSessionCount(),
            trendOf(s), List.of(), DISCLAIMER));
    }

    @PostMapping("/reports/{id}/share-links")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public ApiResponse<ShareLinkCreated> createLink(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                       @Valid @RequestBody CreateLink r) {
        requireOwner(userId);
        ShareReport s = reportOf(id, household.idOf(userId));
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        ShareLink l = links.save(new ShareLink(s.getId(), hash(token), r.scope(), now.plusDays(r.expiresInDays()), now));
        return ApiResponse.ok(new ShareLinkCreated(l.getId(), publicUrl + "/share/" + token, l.getExpiresAt()));
    }

    @GetMapping("/reports/{id}/share-links")
    public ApiResponse<List<ShareLinkItem>> listLinks(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        ShareReport s = reportOf(id, household.idOf(userId));
        return ApiResponse.ok(links.findByReportIdOrderByIdDesc(s.getId()).stream()
            .map(l -> new ShareLinkItem(l.getId(), l.getScope(), l.getExpiresAt(), l.getRevokedAt(), l.getAccessCount(), l.getLastAccessedAt()))
            .toList());
    }

    @DeleteMapping("/share-links/{linkId}")
    @Transactional
    public ApiResponse<Void> revoke(@AuthenticationPrincipal Long userId, @PathVariable Long linkId) {
        requireOwner(userId);
        Long hid = household.idOf(userId);
        ShareLink l = links.findById(linkId).orElseThrow(() -> notFound());
        reportOf(l.getReportId(), hid); // 다른 가구의 링크는 존재하지 않는 것처럼 404
        l.revoke(LocalDateTime.now(ZoneOffset.UTC));
        return ApiResponse.ok(null);
    }

    /** 로그인 없이 열람. 만료·폐기를 검사하고 접근을 기록한다. 가구·사용자 정보는 내보내지 않는다. */
    @GetMapping("/share/{token}")
    @Transactional
    public ApiResponse<SharedView> view(@PathVariable String token) {
        ShareLink l = links.findByTokenHash(hash(token))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "LINK_NOT_FOUND", "링크를 찾을 수 없습니다."));
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (l.getRevokedAt() != null) throw new ApiException(HttpStatus.GONE, "LINK_REVOKED", "폐기된 링크입니다.");
        if (!l.getExpiresAt().isAfter(now)) throw new ApiException(HttpStatus.GONE, "LINK_EXPIRED", "만료된 링크입니다.");
        l.recordAccess(now);
        ShareReport s = reports.findById(l.getReportId()).orElseThrow();
        Pet pet = pets.findById(s.getPetId()).orElseThrow();
        return ApiResponse.ok(new SharedView(new SharedPet(pet.getName(), pet.getSpecies()), new Period(s.getFromDate(), s.getToDate()),
            trendOf(s), List.of(), DISCLAIMER)); // 대표 클립은 클립 생성 기능 이후에 채운다
    }

    private List<ProgressService.ProgressPoint> trendOf(ShareReport s) {
        try {
            return om.readValue(s.getTrendJson(), new TypeReference<List<ProgressService.ProgressPoint>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private void requireOwner(Long userId) {
        boolean owner = members.findByUserId(userId).map(m -> "OWNER".equals(m.getRole())).orElse(false);
        if (!owner) throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "가구 소유자만 할 수 있습니다.");
    }

    private void petOf(Long petId, Long hid) {
        pets.findByIdAndHouseholdId(petId, hid)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PET_NOT_FOUND", "반려동물을 찾을 수 없습니다."));
    }

    private ShareReport reportOf(Long id, Long hid) {
        return reports.findByIdAndHouseholdId(id, hid)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "REPORT_NOT_FOUND", "리포트를 찾을 수 없습니다."));
    }

    private ApiException notFound() { return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "링크를 찾을 수 없습니다."); }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
