package com.danyeoolgae.service;

import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.entity.SessionStatus;
import com.danyeoolgae.entity.ShareReport;
import com.danyeoolgae.infra.storage.VideoStorage;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.repository.SessionRepository;
import com.danyeoolgae.service.EvidenceService.Reason;
import com.danyeoolgae.service.analysis.Evidence;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * E001 기간 리포트의 대표 장면. 외출마다 한 장면을 분석할 때 찍은 캡처로 보여 준다.
 * 영상 주소를 주면 그 외출 전체를 볼 수 있으므로 밖으로 나가는 화면에는 사진만 넣는다.
 */
@Service
public class ReportClipService {
    /** 전문가가 한눈에 볼 수 있는 수(제안값). */
    public static final int MAX_CLIPS = 6;
    /** 외출마다 하나씩 보여 주는 목록의 최대 수(제안값). */
    public static final int MAX_LIST = 60;
    /** 링크를 폐기한 뒤에도 사진 주소가 오래 살아 있지 않게 짧게 둔다. */
    static final int IMAGE_TTL = 600;
    private static final List<Reason> UNEASY = List.of(Reason.ONSET, Reason.PACING, Reason.DOOR, Reason.ABNORMAL), CALM = List.of(Reason.CALM, Reason.REST);

    public record ReportClip(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long sessionId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SharedClip scene) {}
    /** 로그인 없이도 보는 장면. 식별자를 넣지 않는다. */
    public record SharedClip(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "외출을 시작한 시각. 한국 시각, 시간대 없음") LocalDateTime startedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"STABLE", "MILD", "ANXIOUS"}) String grade,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int anxietyIndex,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이 장면을 고른 이유") Reason reason,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int startSec,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int endSec,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String zone,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "사진 주소. 로그인하면 1시간, 공유 링크에서는 10분 유효") String imageUrl) {}
    /** 링크에 저장하는 값. 소유자가 보고 고른 구간인지 열 때 다시 확인한다. */
    record Chosen(Long sessionId, int startSec, int endSec) {}

    private final SessionRepository sessions;
    private final SessionMetricsRepository metrics;
    private final EvidenceService evidence;
    private final VideoStorage storage;
    private final ObjectMapper om;

    public ReportClipService(SessionRepository sessions, SessionMetricsRepository metrics, EvidenceService evidence, VideoStorage storage, ObjectMapper om) {
        this.sessions = sessions;
        this.metrics = metrics;
        this.evidence = evidence;
        this.storage = storage;
        this.om = om;
    }

    public List<ReportClip> of(ShareReport r) { return of(r, MAX_CLIPS); }

    /** 불안지수가 높은 외출부터 고르고 날짜 순으로 준다. 사진을 지웠거나 만들지 않은 외출은 건너뛴다. */
    public List<ReportClip> of(ShareReport r, int max) {
        LocalDateTime end = r.getToDate().plusDays(1).atStartOfDay();
        List<SessionMetrics> scored = metrics.scoredFrom(r.getPetId(), r.getFromDate().atStartOfDay());
        Map<Long, Session> byId = sessions.findAllById(scored.stream().map(SessionMetrics::getSessionId).toList()).stream()
            .filter(s -> s.getStartedAt().isBefore(end)).collect(Collectors.toMap(Session::getId, Function.identity()));
        return scored.stream().filter(m -> byId.containsKey(m.getSessionId()))
            .sorted(Comparator.comparing(SessionMetrics::getAnxietyIndex).reversed())
            .map(m -> clip(byId.get(m.getSessionId()), m, EvidenceService.VIDEO_TTL)).flatMap(Optional::stream).limit(max)
            .sorted(Comparator.comparing(c -> c.scene().startedAt())).toList();
    }

    /** 고른 외출의 장면을 저장할 값으로 바꾼다. 리포트에 없는 외출이 섞여 있으면 비어 있다. */
    public Optional<String> choose(ShareReport r, Collection<Long> sessionIds) {
        List<Chosen> chosen = of(r).stream().filter(c -> sessionIds.contains(c.sessionId()))
            .map(c -> new Chosen(c.sessionId(), c.scene().startSec(), c.scene().endSec())).toList();
        if (chosen.isEmpty() || chosen.size() != sessionIds.stream().distinct().count()) return Optional.empty();
        try {
            return Optional.of(om.writeValueAsString(chosen));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 링크로 연 사람에게 보여 줄 장면. 다시 분석하거나 고쳐서 장면이 달라졌으면 소유자가 보지 못한 사진이라 뺀다. */
    public List<SharedClip> shared(String clipsJson, Long petId) {
        if (clipsJson == null) return List.of();
        List<Chosen> chosen;
        try {
            chosen = om.readValue(clipsJson, new TypeReference<>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        List<SharedClip> out = new ArrayList<>();
        for (Chosen c : chosen) {
            Session s = sessions.findById(c.sessionId()).orElse(null);
            if (s == null) continue;
            metrics.findBySessionId(s.getId()).stream().filter(m -> m.getPetId().equals(petId) && m.getAnxietyIndex() != null).findFirst()
                .flatMap(m -> clip(s, m, IMAGE_TTL)).map(ReportClip::scene)
                .filter(x -> x.startSec() == c.startSec() && x.endSec() == c.endSec()).ifPresent(out::add);
        }
        return out;
    }

    private Optional<ReportClip> clip(Session s, SessionMetrics m, int ttl) {
        if (s.getStatus() != SessionStatus.ANALYZED || s.getFilesDeletedAt() != null) return Optional.empty();
        List<Reason> first = "STABLE".equals(m.getGrade()) ? CALM : UNEASY, then = first == CALM ? UNEASY : CALM;
        List<Reason> order = new ArrayList<>(first);
        order.addAll(then);
        order.add(Reason.ACTIVE);
        List<Evidence.Moment> moments = evidence.moments(s, m).stream().filter(e -> e.snapshotKey() != null).toList();
        return order.stream().map(reason -> moments.stream().filter(e -> e.reasons().contains(reason.name())).findFirst().map(e -> {
            String url = storage.presignSessionFile(s.getId(), e.snapshotKey(), ttl);
            return url == null ? null : new ReportClip(s.getId(),
                new SharedClip(s.getStartedAt(), m.getGrade(), m.getAnxietyIndex(), reason, e.startSec(), e.endSec(), e.zone(), url));
        }).orElse(null)).filter(Objects::nonNull).findFirst();
    }
}
