package com.danyeoolgae.controller;

import com.danyeoolgae.entity.OutboxEvent;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.repository.OutboxRepository;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.entity.SessionPet;
import com.danyeoolgae.entity.SessionStatus;
import com.danyeoolgae.repository.SessionPetRepository;
import com.danyeoolgae.repository.SessionRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.EventStream;
import com.danyeoolgae.service.MetricsService;
import com.danyeoolgae.service.SessionEventService;
import com.danyeoolgae.service.TrackService;
import com.danyeoolgae.service.ZoneService;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.SceneRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import com.danyeoolgae.config.TimeConfig;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/sessions")
public class SessionController {
    private final SessionRepository sessions;
    private final SessionPetRepository sessionPets;
    private final SceneRepository scenes;
    private final PetRepository pets;
    private final CurrentHousehold household;
    private final SessionEventService eventService;
    private final SessionMetricsRepository metrics;
    private final Clock clock;
    private final TrackService trackService;
    private final ZoneService zones;
    private final MetricsService metricsService;
    private final OutboxRepository outbox;
    private final ApplicationEventPublisher events;
    private static final LocalDate EARLIEST = LocalDate.of(1970, 1, 1), LATEST = LocalDate.of(9998, 12, 31);
    /** 거를 수 있는 가장 긴 외출. 하루보다 긴 영상은 올라오지 않는다. */
    private static final int MAX_MINUTES = 24 * 60;
    static final int CLOCK_SKEW_MINUTES = 5; // 기기 시계 오차 허용
    static final String STARTED_AT = "세션 시작 시각. 한국 시각 기준, 시간대 없음(yyyy-MM-ddTHH:mm:ss, 소수 초가 붙을 수 있음)";

    public SessionController(SessionRepository sessions, SessionPetRepository sessionPets, SceneRepository scenes,
                             PetRepository pets, CurrentHousehold household, SessionEventService eventService,
                             SessionMetricsRepository metrics, Clock clock, TrackService trackService, ZoneService zones,
                             OutboxRepository outbox, ApplicationEventPublisher events, MetricsService metricsService) {
        this.metricsService = metricsService;
        this.outbox = outbox;
        this.events = events;
        this.zones = zones;
        this.trackService = trackService;
        this.sessions = sessions;
        this.sessionPets = sessionPets;
        this.scenes = scenes;
        this.pets = pets;
        this.household = household;
        this.eventService = eventService;
        this.metrics = metrics;
        this.clock = clock;
    }

    public record CreateSession(@NotNull Long sceneId, @NotEmpty List<Long> petIds, @NotBlank String mode,
                                @Min(1) @Max(720) Integer plannedMinutes,
                                @Schema(description = STARTED_AT + ". 생략하면 현재 시각")
                                @JsonFormat(lenient = OptBoolean.FALSE) LocalDateTime startedAt,
                                @Schema(description = "이 영상 화면에 맞춰 정한 구역. 분석에 이 값을 쓰고, 다음에 다시 쓰도록 장면에도 저장한다. 빈 목록이면 구역 없이 분석하고 장면은 그대로 둔다. 생략하면 장면의 구역을 쓴다")
                                @Valid @Size(max = 20) List<ZoneService.ZoneIn> zones,
                                @Schema(description = "false면 zones를 이 외출에만 쓰고 장면의 구역은 바꾸지 않는다. 생략하면 true") Boolean saveZones) {} // Z를 버리지 않고 거부
    public record ChangeStart(@NotNull @Schema(description = STARTED_AT) @JsonFormat(lenient = OptBoolean.FALSE) LocalDateTime startedAt) {}
    public record Started(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = STARTED_AT) LocalDateTime startedAt,
                          @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "외출의 순서가 바뀌어 점수를 다시 계산했다") boolean rescored) {}
    public record SessionCreated(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SessionStatus status) {}
    public record SessionDetail(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SessionStatus status, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Double progress,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String mode, @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String modelVersion,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = STARTED_AT) LocalDateTime startedAt,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean needsAssignment,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Long> petIds,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PetGrade> petGrades) {}
    public enum Sort { LATEST, OLDEST, ANXIETY_HIGH, ANXIETY_LOW }
    public record PetGrade(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId,
                           @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"STABLE", "MILD", "ANXIOUS", "UNKNOWN"}) String grade) {}
    public record Item(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Long> petIds, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SessionStatus status,
                       @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, allowableValues = {"STABLE", "MILD", "ANXIOUS", "UNKNOWN"}) String grade,
                       @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = STARTED_AT) LocalDateTime startedAt,
                       @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean needsAssignment, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PetGrade> petGrades,
                       @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "영상 길이(초). 분석이 끝나야 안다") Integer durationSec) {}
    public record PageDto(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Item> items, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int page, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long totalElements) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public ApiResponse<SessionCreated> create(@AuthenticationPrincipal Long userId, @Valid @RequestBody CreateSession r) {
        Long hid = household.idOf(userId);
        if (!"UPLOAD".equals(r.mode())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "현재는 UPLOAD 모드만 지원합니다(LIVE는 준비 중).");
        }
        LocalDateTime now = LocalDateTime.now(clock.withZone(TimeConfig.KOREA));
        if (r.startedAt() != null) requirePast(r.startedAt(), now);
        scenes.findByIdAndHouseholdId(r.sceneId(), hid)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SCENE_NOT_FOUND", "장면을 찾을 수 없습니다."));
        for (Long petId : r.petIds()) {
            pets.findByIdAndHouseholdIdAndDeletedAtIsNull(petId, hid)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "우리 가구의 반려동물이 아닙니다."));
        }
        Session s = new Session(hid, r.sceneId(), r.mode(), r.plannedMinutes(), r.startedAt() != null ? r.startedAt() : now, now);
        if (r.zones() != null) {
            s.setZonesJson(zones.snapshot(r.zones()));
            if (!r.zones().isEmpty() && !Boolean.FALSE.equals(r.saveZones())) zones.replace(r.sceneId(), r.zones());
        }
        sessions.save(s);
        r.petIds().stream().distinct().forEach(id -> sessionPets.save(new SessionPet(s.getId(), id)));
        return ApiResponse.ok(new SessionCreated(s.getId(), s.getStatus()));
    }

    @GetMapping("/{id}")
    public ApiResponse<SessionDetail> detail(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        Session s = sessions.findByIdAndHouseholdId(id, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "세션을 찾을 수 없습니다."));
        List<Long> petIds = sessionPets.findBySessionIdIn(List.of(id)).stream().map(SessionPet::getPetId).toList();
        List<SessionMetrics> rows = metrics.findBySessionId(id);
        boolean needsAssignment = petIds.size() > 1 && s.getStatus() == SessionStatus.ANALYZED && rows.isEmpty()
            && trackService.withTracks(List.of(id)).contains(id);
        return ApiResponse.ok(new SessionDetail(s.getId(), s.getStatus(), s.getProgress(), s.getMode(), s.getModelVersion(), s.getStartedAt(),
            needsAssignment, petIds, petGrades(rows)));
    }

    /** S002 시작 시각을 고친다. 파일 정보로 추정한 값이 틀릴 수 있어서다. 외출의 순서가 바뀌면 그 아이들의 점수를 새 순서로 다시 계산한다. */
    @PatchMapping("/{id}")
    @Transactional
    public ApiResponse<Started> changeStart(@AuthenticationPrincipal Long userId, @PathVariable Long id, @Valid @RequestBody ChangeStart r) {
        Session s = sessions.lock(id, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "세션을 찾을 수 없습니다."));
        requirePast(r.startedAt(), LocalDateTime.now(clock.withZone(TimeConfig.KOREA)));
        LocalDateTime before = s.getStartedAt();
        s.changeStart(r.startedAt());
        sessions.flush();
        boolean rescored = false;
        for (SessionMetrics m : metrics.findBySessionId(id)) rescored |= metricsService.reordered(m, before, r.startedAt());
        events.publishEvent(EventStream.SessionChanged.of(s));
        return ApiResponse.ok(new Started(id, s.getStartedAt(), rescored));
    }

    private static void requirePast(LocalDateTime startedAt, LocalDateTime now) {
        if (startedAt.isAfter(now.plusMinutes(CLOCK_SKEW_MINUTES))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "시작 시각은 미래일 수 없습니다.");
        }
    }

    /** S007 올려 둔 영상을 다시 분석한다. 끝나면 이전 결과를 바꾸고, 실패하면 이전 결과를 그대로 둔다. */
    @PostMapping("/{id}/reanalyze")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    public ApiResponse<SessionCreated> reanalyze(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        Session s = sessions.lock(id, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "세션을 찾을 수 없습니다."));
        if (s.getStatus() != SessionStatus.ANALYZED && s.getStatus() != SessionStatus.FAILED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_SESSION_STATE", "분석이 끝난 세션만 다시 분석할 수 있습니다.");
        }
        if (s.getFilesDeletedAt() != null) {
            throw new ApiException(HttpStatus.GONE, "VIDEO_EXPIRED", "보관 기간이 지나 영상이 지워졌습니다.");
        }
        s.moveTo(SessionStatus.ENDED);
        s.setProgress(0.0);
        outbox.save(OutboxEvent.analysisRequested(s));
        events.publishEvent(EventStream.SessionChanged.of(s));
        return ApiResponse.ok(new SessionCreated(s.getId(), s.getStatus()));
    }

    @GetMapping("/{id}/events")
    public ApiResponse<List<SessionEventService.Event>> events(
            @AuthenticationPrincipal Long userId, @PathVariable Long id,
            @Parameter(schema = @Schema(allowableValues = {"STATE", "ABNORMAL"}))
            @RequestParam(required = false) String type) {
        Session s = sessions.findByIdAndHouseholdId(id, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "세션을 찾을 수 없습니다."));
        if (type != null && !"STATE".equals(type) && !"ABNORMAL".equals(type)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "type은 STATE 또는 ABNORMAL이어야 합니다.");
        }
        if (s.getStatus() != SessionStatus.ANALYZED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_SESSION_STATE", "분석이 끝난 세션만 볼 수 있습니다.");
        }
        return ApiResponse.ok(eventService.timeline(id, type));
    }

    @GetMapping
    public ApiResponse<PageDto> list(@AuthenticationPrincipal Long userId,
                                     @RequestParam(required = false) Long petId,
                                     @RequestParam(required = false) SessionStatus status,
                                     @Parameter(description = "외출 시작일. 이날부터") @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                     @Parameter(description = "외출 시작일. 이날까지") @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                     @Parameter(description = "외출 시간(분). 이만큼부터") @RequestParam(required = false) Integer minMinutes,
                                     @Parameter(description = "외출 시간(분). 이만큼까지. 30이면 30분 59초도 들어간다") @RequestParam(required = false) Integer maxMinutes,
                                     @Parameter(description = "정렬. 불안지수로 세우면 점수가 없는 기록은 맨 뒤에 온다") @RequestParam(defaultValue = "LATEST") Sort sort,
                                     @RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "20") int size) {
        int min = minMinutes == null ? 0 : minMinutes, max = maxMinutes == null ? MAX_MINUTES : maxMinutes;
        if (min < 0 || max > MAX_MINUTES || min > max) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "외출 시간은 0분부터 " + MAX_MINUTES + "분 사이에서 시작이 끝보다 크지 않게 정해 주세요.");
        }
        Page<Session> p = sessions.search(household.idOf(userId), status, petId, (from == null ? EARLIEST : from).atStartOfDay(),
            (to == null ? LATEST : to).plusDays(1).atStartOfDay(), minMinutes == null && maxMinutes == null, min * 60, (max + 1) * 60, sort.name(),
            PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)));
        List<Long> ids = p.getContent().stream().map(Session::getId).toList();
        Map<Long, List<Long>> petsBySession = sessionPets
            .findBySessionIdIn(ids).stream()
            .collect(Collectors.groupingBy(SessionPet::getSessionId, Collectors.mapping(SessionPet::getPetId, Collectors.toList())));
        // 지표는 분석이 끝난 세션에만 있다. 한 번에 가져와 세션마다 조회하지 않는다.
        Map<Long, List<SessionMetrics>> metricsBySession = metrics.findBySessionIdIn(ids).stream()
            .collect(Collectors.groupingBy(SessionMetrics::getSessionId));
        Set<Long> unassigned = trackService.withTracks(p.getContent().stream()
            .filter(s -> s.getStatus() == SessionStatus.ANALYZED && petsBySession.getOrDefault(s.getId(), List.of()).size() > 1
                && !metricsBySession.containsKey(s.getId()))
            .map(Session::getId).toList());
        List<Item> items = p.getContent().stream().map(s -> {
            List<Long> pets = petsBySession.getOrDefault(s.getId(), List.of());
            List<SessionMetrics> rows = metricsBySession.getOrDefault(s.getId(), List.of());
            List<PetGrade> grades = petGrades(rows);
            // 여러 마리 세션은 대표 등급이 없다. 아이별 등급은 petGrades
            String grade = pets.size() == 1 && !grades.isEmpty() ? grades.get(0).grade() : null;
            return new Item(s.getId(), pets, s.getStatus(), grade, s.getStartedAt(), unassigned.contains(s.getId()), grades,
                rows.isEmpty() ? null : rows.get(0).getDurationSec());
        }).toList();
        return ApiResponse.ok(new PageDto(items, p.getNumber(), p.getTotalElements()));
    }

    /** 목록과 상세가 같이 쓴다. petId 순. */
    private static List<PetGrade> petGrades(List<SessionMetrics> rows) {
        return rows.stream().sorted(Comparator.comparing(SessionMetrics::getPetId))
            .map(m -> new PetGrade(m.getPetId(), m.getGrade())).toList();
    }
}
