package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.entity.SessionStatus;
import com.danyeoolgae.entity.ShareLink;
import com.danyeoolgae.entity.ShareReport;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.repository.SessionRepository;
import com.danyeoolgae.repository.ShareLinkRepository;
import com.danyeoolgae.repository.ShareReportRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.NarrativeService;
import com.danyeoolgae.service.ProgressService;
import com.danyeoolgae.service.ReportClipService;
import com.danyeoolgae.service.SessionReportService;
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
import jakarta.validation.constraints.Size;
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
import java.util.Optional;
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
    static final String DISCLAIMER = SessionReportService.DISCLAIMER;

    private final ShareReportRepository reports;
    private final ShareLinkRepository links;
    private final PetRepository pets;
    private final SessionRepository sessions;
    private final SessionMetricsRepository metrics;
    private final SessionReportService sessionReports;
    private final ProgressService progress;
    private final CurrentHousehold household;
    private final NarrativeService narratives;
    private final ReportClipService clips;
    private final ObjectMapper om;
    private final String publicUrl;
    private final SecureRandom random = new SecureRandom();

    public ShareController(ShareReportRepository reports, ShareLinkRepository links, PetRepository pets,
                           ProgressService progress, CurrentHousehold household,
                           ObjectMapper om, @Value("${app.public-url}") String publicUrl,
                           SessionRepository sessions, SessionMetricsRepository metrics, SessionReportService sessionReports, NarrativeService narratives, ReportClipService clips) {
        this.clips = clips;
        this.narratives = narratives;
        this.sessions = sessions;
        this.metrics = metrics;
        this.sessionReports = sessionReports;
        this.reports = reports;
        this.links = links;
        this.pets = pets;
        this.progress = progress;
        this.household = household;
        this.om = om;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    public record CreateReport(@NotNull LocalDate fromDate, @NotNull LocalDate toDate, List<Long> clipIds) {}
    public record CreateLink(@NotNull @Min(1) @Max(30) Integer expiresInDays,
                             @NotBlank @Pattern(regexp = "SUMMARY|SUMMARY_WITH_CLIPS") String scope,
                             @Schema(description = "SUMMARY_WITH_CLIPS일 때 보여 줄 장면의 외출. 리포트의 clips에 있는 것만") @Size(max = ReportClipService.MAX_CLIPS) List<@NotNull Long> clipSessionIds) {}

    /** 링크 시각은 저장·비교·응답 모두 UTC. 다른 화면 시각(한국 시각)과 다르다. */
    static final String UTC = "UTC 기준, 시간대 없음";

    public record ReportCreated(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long reportId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"READY"}) String status, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sessionCount) {}
    public record ReportListItem(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long reportId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate fromDate, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate toDate, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sessionCount) {}
    public record ReportList(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReportListItem> items, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int page, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long totalElements) {}
    public record TrendReport(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long reportId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate fromDate, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate toDate,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sessionCount, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ProgressService.ProgressPoint> trend,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "외출마다 하나씩 고른 대표 장면. 불안지수가 높은 외출부터 최대 6개를 날짜 순으로 준다") List<ReportClipService.ReportClip> clips,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String disclaimer,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "전문가가 읽을 요약. 만들지 않았으면 null") String summary,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "요약을 만들 수 있는 서버인지") boolean summaryAvailable) {}
    public record ShareLinkCreated(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long linkId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String url,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "만료 시각. " + UTC) LocalDateTime expiresAt) {}
    public record ShareLinkItem(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long linkId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"SUMMARY", "SUMMARY_WITH_CLIPS"}) String scope,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "만료 시각. " + UTC) LocalDateTime expiresAt,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "폐기 시각. " + UTC) LocalDateTime revokedAt,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int accessCount,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "마지막 열람 시각. " + UTC) LocalDateTime lastAccessedAt) {}
    public record SharedPet(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"DOG", "CAT"}) String species) {}
    public record Period(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate from, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate to) {}
    public record CreateSessionLink(@NotNull Long petId, @NotNull @Min(1) @Max(30) Integer expiresInDays) {}
    /** 외출 하나의 리포트. 영상과 캡처는 넣지 않는다. */
    public record SharedOuting(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "한국 시각, 시간대 없음") LocalDateTime startedAt,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"STABLE", "MILD", "ANXIOUS", "UNKNOWN"}) String grade,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyIndex, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean learning,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer calmAfterSec, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyOnsetSec,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SessionReportService.ReportCharts charts,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "바로 앞 외출과의 불안지수 차이") Integer anxietyIndexDelta,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<SessionReportService.Recommendation> recommendations) {}
    /** 로그인 없이 보는 응답. 반려동물·가구·사용자 식별자를 넣지 않는다. */
    public record SharedView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) SharedPet pet, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Period period, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ProgressService.ProgressPoint> trend,
                             @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "소유자가 고른 대표 장면. 고르지 않았으면 비어 있다") List<ReportClipService.SharedClip> clips, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String disclaimer,
                             @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "외출 하나를 공유한 링크일 때만. 이때 trend는 비어 있다") SharedOuting outing,
                             @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "기간 리포트의 요약. 소유자가 만들지 않았으면 null") String summary) {}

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
            trendOf(s), clips.of(s), DISCLAIMER, s.getSummary(), narratives.enabled()));
    }

    /** E001 기간 안의 외출마다 하나씩 고른 장면. 리포트의 clips보다 많이 준다(최대 60개, 날짜 순). */
    @GetMapping("/reports/{id}/clips")
    public ApiResponse<List<ReportClipService.ReportClip>> clips(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        return ApiResponse.ok(clips.of(reportOf(id, household.idOf(userId)), ReportClipService.MAX_LIST));
    }

    public record ReportSummary(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String summary) {}

    /** E001 요약 만들기. 이미 있으면 그대로 준다. 공유 링크로 밖에 나가는 문장이라 소유자만 만들고 지운다. */
    @PostMapping("/reports/{id}/summary")
    public ApiResponse<ReportSummary> createSummary(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        household.requireOwner(userId);
        ShareReport s = reportOf(id, household.idOf(userId));
        if (s.getSummary() != null) return ApiResponse.ok(new ReportSummary(s.getSummary()));
        String name = pets.findById(s.getPetId()).map(Pet::getName).orElseThrow();
        String text = narratives.summarize(id, s.getHouseholdId(), name, trendOf(s));
        reports.saveSummary(id, text);
        return ApiResponse.ok(new ReportSummary(text));
    }

    @DeleteMapping("/reports/{id}/summary")
    public ApiResponse<Void> deleteSummary(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        household.requireOwner(userId);
        reports.saveSummary(reportOf(id, household.idOf(userId)).getId(), null);
        return ApiResponse.ok(null);
    }

    @PostMapping("/reports/{id}/share-links")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public ApiResponse<ShareLinkCreated> createLink(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                       @Valid @RequestBody CreateLink r) {
        household.requireOwner(userId);
        ShareReport s = reportOf(id, household.idOf(userId));
        String chosen = !"SUMMARY_WITH_CLIPS".equals(r.scope()) || r.clipSessionIds() == null || r.clipSessionIds().isEmpty() ? null : clips.choose(s, r.clipSessionIds())
            .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "CLIPS_CHANGED", "고른 장면이 바뀌었습니다. 새로고침한 뒤 다시 골라 주세요."));
        String token = newToken();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        ShareLink l = links.save(new ShareLink(s.getId(), hash(token), r.scope(), now.plusDays(r.expiresInDays()), now).withClips(chosen));
        return ApiResponse.ok(issued(l, token));
    }

    /** E002 외출 하나의 리포트를 여는 링크. 여는 사람은 그때의 리포트를 본다. */
    @PostMapping("/sessions/{id}/share-links")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public ApiResponse<ShareLinkCreated> createSessionLink(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                           @Valid @RequestBody CreateSessionLink r) {
        household.requireOwner(userId);
        sessionOf(id, household.idOf(userId));
        metricsOf(id, r.petId()).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "INVALID_SESSION_STATE", "리포트가 나온 외출만 공유할 수 있습니다."));
        String token = newToken();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        return ApiResponse.ok(issued(links.save(ShareLink.ofSession(id, r.petId(), hash(token), now.plusDays(r.expiresInDays()), now)), token));
    }

    @GetMapping("/sessions/{id}/share-links")
    public ApiResponse<List<ShareLinkItem>> listSessionLinks(@AuthenticationPrincipal Long userId, @PathVariable Long id, @RequestParam Long petId) {
        sessionOf(id, household.idOf(userId));
        return ApiResponse.ok(links.findBySessionIdAndPetIdOrderByIdDesc(id, petId).stream().map(ShareController::item).toList());
    }

    private String newToken() {
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private ShareLinkCreated issued(ShareLink l, String token) {
        return new ShareLinkCreated(l.getId(), publicUrl + "/share/" + token, l.getExpiresAt());
    }

    private static ShareLinkItem item(ShareLink l) {
        return new ShareLinkItem(l.getId(), l.getScope(), l.getExpiresAt(), l.getRevokedAt(), l.getAccessCount(), l.getLastAccessedAt());
    }

    private Session sessionOf(Long id, Long hid) {
        return sessions.findByIdAndHouseholdId(id, hid)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "세션을 찾을 수 없습니다."));
    }

    private Optional<SessionMetrics> metricsOf(Long sessionId, Long petId) {
        return metrics.findBySessionId(sessionId).stream().filter(m -> m.getPetId().equals(petId)).findFirst();
    }

    @GetMapping("/reports/{id}/share-links")
    public ApiResponse<List<ShareLinkItem>> listLinks(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        ShareReport s = reportOf(id, household.idOf(userId));
        return ApiResponse.ok(links.findByReportIdOrderByIdDesc(s.getId()).stream()
            .map(ShareController::item).toList());
    }

    @DeleteMapping("/share-links/{linkId}")
    @Transactional
    public ApiResponse<Void> revoke(@AuthenticationPrincipal Long userId, @PathVariable Long linkId) {
        household.requireOwner(userId);
        Long hid = household.idOf(userId);
        ShareLink l = links.findById(linkId).orElseThrow(() -> notFound());
        if (l.getReportId() == null) sessionOf(l.getSessionId(), hid);
        else reportOf(l.getReportId(), hid); // 다른 가구의 링크는 존재하지 않는 것처럼 404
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
        if (l.getReportId() == null) return ApiResponse.ok(outing(l));
        ShareReport s = reports.findById(l.getReportId()).orElseThrow();
        Pet pet = pets.findById(s.getPetId()).orElseThrow();
        return ApiResponse.ok(new SharedView(new SharedPet(pet.getName(), pet.getSpecies()), new Period(s.getFromDate(), s.getToDate()),
            trendOf(s), clips.shared(l.getClipsJson(), s.getPetId()), DISCLAIMER, null, s.getSummary()));
    }

    private SharedView outing(ShareLink l) {
        Session s = sessions.findById(l.getSessionId()).orElseThrow();
        // 다시 분석하거나 아이를 다시 지정하는 동안에는 보여 줄 리포트가 없다
        SessionMetrics m = (s.getStatus() == SessionStatus.ANALYZED ? metricsOf(s.getId(), l.getPetId()) : Optional.<SessionMetrics>empty())
            .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "REPORT_NOT_READY", "리포트를 다시 만들고 있습니다."));
        SessionReportService.SessionReport r = sessionReports.of(s, m);
        Pet pet = pets.findById(l.getPetId()).orElseThrow();
        LocalDate day = s.getStartedAt().toLocalDate();
        return new SharedView(new SharedPet(pet.getName(), pet.getSpecies()), new Period(day, day), List.of(), List.of(), DISCLAIMER,
            new SharedOuting(s.getStartedAt(), r.grade(), r.anxietyIndex(), r.learning(), m.getCalmAfterSec(), m.getAnxietyOnsetSec(),
                r.charts(), r.comparison().anxietyIndexDelta(), r.recommendations()), null);
    }

    private List<ProgressService.ProgressPoint> trendOf(ShareReport s) {
        try {
            return om.readValue(s.getTrendJson(), new TypeReference<List<ProgressService.ProgressPoint>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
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
