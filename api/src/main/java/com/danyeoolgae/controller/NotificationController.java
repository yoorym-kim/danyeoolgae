package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Notification;
import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.entity.SessionPet;
import com.danyeoolgae.repository.NotificationRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.repository.SessionPetRepository;
import com.danyeoolgae.repository.SessionRepository;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** N008 알림 목록·읽음, N001 반려동물별 이탈 알림 목록. */
@RestController
@RequestMapping("/api/v1")
public class NotificationController {
    private final NotificationRepository repo;
    private final PetRepository pets;
    private final CurrentHousehold household;
    private final SessionRepository sessions;
    private final SessionPetRepository sessionPets;
    private final SessionMetricsRepository metrics;

    public NotificationController(NotificationRepository repo, PetRepository pets, CurrentHousehold household,
                                  SessionRepository sessions, SessionPetRepository sessionPets, SessionMetricsRepository metrics) {
        this.sessions = sessions;
        this.sessionPets = sessionPets;
        this.metrics = metrics;
        this.repo = repo;
        this.pets = pets;
        this.household = household;
    }

    static final String CREATED_AT = "알림 생성 시각. 한국 시각 기준, 시간대 없음(yyyy-MM-ddTHH:mm:ss, 소수 초가 붙을 수 있음)";

    public record NotificationItem(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long notificationId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"ANALYSIS_DONE", "ANALYSIS_FAILED", "BASELINE_DEVIATION", "DAILY_DIGEST"}) String type, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Long sessionId,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Long petId,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = CREATED_AT) LocalDateTime createdAt, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean read,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "DAILY_DIGEST가 요약한 날(한국 시각). 다른 알림은 null") LocalDate date,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "DAILY_DIGEST에서 그날 분석이 끝난 외출 수. 다른 알림은 null") Integer sessions,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이 알림이 말하는 아이들. petId가 있으면 그 아이, 없으면 외출에 함께 나온 아이 모두") List<NotificationPet> pets,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "외출 시작 시각(한국 시각)") LocalDateTime startedAt,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "영상 길이(초). 분석이 끝나야 안다") Integer durationSec,
                                   @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "BASELINE_DEVIATION에서 평소와 달랐던 지표", allowableValues = {"calmDelay", "onsetEarliness", "doorZoneRatio", "pacingScore"}) String metric) {}
    public record NotificationPet(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
                                  @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, allowableValues = {"STABLE", "MILD", "ANXIOUS", "UNKNOWN"}, description = "지금 그 외출의 등급. 아직 없으면 null") String grade) {}
    public record NotificationPage(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<NotificationItem> items, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int page, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long totalElements) {}
    public record ReadAll(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int updated) {}
    public record Alert(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long alertId,
                        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"BASELINE_DEVIATION"}) String reason,
                        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"calmDelay", "onsetEarliness", "doorZoneRatio", "pacingScore"}) String metric,
                        @JsonProperty("zScore") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Double zScore, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = CREATED_AT) LocalDateTime createdAt) {}
    public record AlertPage(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Alert> items, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int page, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long totalElements) {}

    private static Boolean readFilter(String status) {
        if (status == null) return null;
        return switch (status) {
            case "UNREAD" -> false;
            case "READ" -> true;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "status는 UNREAD 또는 READ입니다.");
        };
    }

    private static PageRequest page(int page, int size) {
        return PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100));
    }

    @GetMapping("/users/me/notifications")
    public ApiResponse<NotificationPage> list(@AuthenticationPrincipal Long userId,
                                                 @RequestParam(required = false) String type,
                                                 @RequestParam(required = false) String status,
                                                 @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "20") int size) {
        Page<Notification> p = repo.search(userId, type, readFilter(status), page(page, size));
        return ApiResponse.ok(new NotificationPage(items(p.getContent()), p.getNumber(), p.getTotalElements()));
    }

    @PutMapping("/users/me/notifications/{id}/read")
    @Transactional
    public ApiResponse<Void> read(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        repo.findByIdAndUserId(id, userId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "알림을 찾을 수 없습니다.")).markRead();
        return ApiResponse.ok(null);
    }

    /** 읽지 않은 내 알림을 모두 읽음으로. 다시 불러도 안전하다. */
    @PutMapping("/users/me/notifications/read")
    @Transactional
    public ApiResponse<ReadAll> readAll(@AuthenticationPrincipal Long userId) {
        return ApiResponse.ok(new ReadAll(repo.markAllRead(userId)));
    }

    @GetMapping("/pets/{petId}/alerts")
    public ApiResponse<AlertPage> alerts(@AuthenticationPrincipal Long userId, @PathVariable Long petId,
                                                   @RequestParam(required = false) String status,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        pets.findByIdAndHouseholdId(petId, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PET_NOT_FOUND", "반려동물을 찾을 수 없습니다."));
        Page<Notification> p = repo.deviationsOfPet(userId, petId, readFilter(status), page(page, size));
        List<Alert> items = p.getContent().stream()
            .map(n -> new Alert(n.getId(), "BASELINE_DEVIATION", n.getMetric(), n.getZScore(), n.getSessionId(), n.getCreatedAt()))
            .toList();
        return ApiResponse.ok(new AlertPage(items, p.getNumber(), p.getTotalElements()));
    }

    /** 외출과 아이 정보는 한 번에 가져와 알림마다 조회하지 않는다. */
    private List<NotificationItem> items(List<Notification> list) {
        List<Long> ids = list.stream().map(Notification::getSessionId).filter(Objects::nonNull).distinct().toList();
        Map<Long, Session> bySession = sessions.findAllById(ids).stream().collect(Collectors.toMap(Session::getId, s -> s));
        Map<Long, List<Long>> together = sessionPets.findBySessionIdIn(ids).stream()
            .collect(Collectors.groupingBy(SessionPet::getSessionId, Collectors.mapping(SessionPet::getPetId, Collectors.toList())));
        Map<Long, List<SessionMetrics>> scored = metrics.findBySessionIdIn(ids).stream().collect(Collectors.groupingBy(SessionMetrics::getSessionId));
        Map<Long, String> names = pets.findAllById(Stream.concat(list.stream().map(Notification::getPetId).filter(Objects::nonNull),
            together.values().stream().flatMap(List::stream)).distinct().toList()).stream().collect(Collectors.toMap(Pet::getId, Pet::getName));
        return list.stream().map(n -> {
            Session s = bySession.get(n.getSessionId());
            List<SessionMetrics> rows = scored.getOrDefault(n.getSessionId(), List.of());
            List<Long> who = n.getPetId() != null ? List.of(n.getPetId()) : together.getOrDefault(n.getSessionId(), List.of());
            return new NotificationItem(n.getId(), n.getType(), n.getSessionId(), n.getPetId(), n.getCreatedAt(), n.isRead(),
                n.getDigestDate(), n.getDigestSessions(),
                who.stream().sorted().map(id -> new NotificationPet(id, names.get(id),
                    rows.stream().filter(m -> m.getPetId().equals(id)).map(SessionMetrics::getGrade).findFirst().orElse(null))).toList(),
                s == null ? null : s.getStartedAt(), rows.isEmpty() ? null : rows.get(0).getDurationSec(), n.getMetric());
        }).toList();
    }
}
