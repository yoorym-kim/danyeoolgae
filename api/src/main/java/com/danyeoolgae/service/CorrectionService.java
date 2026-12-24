package com.danyeoolgae.service;

import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionCorrection;
import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.repository.SessionCorrectionRepository;
import com.danyeoolgae.repository.SessionRepository;
import com.danyeoolgae.service.analysis.Corrections;
import com.danyeoolgae.service.analysis.Corrections.Correction;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** R009 보호자가 고친 구간을 저장하고 지표와 점수를 다시 계산한다. 원본 분석 결과는 바꾸지 않는다. */
@Service
public class CorrectionService {
    public record Score(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"STABLE", "MILD", "ANXIOUS", "UNKNOWN"}) String grade,
                        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer anxietyIndex) {
        static Score of(SessionMetrics m) { return new Score(m.getGrade(), m.getAnxietyIndex()); }
    }
    public record Applied(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Correction> items,
                          @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Score before,
                          @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Score after) {}

    private final SessionRepository sessions;
    private final SessionReportService reports;
    private final SessionCorrectionRepository corrections;
    private final EvidenceService evidence;
    private final MetricsService metrics;
    private final ApplicationEventPublisher events;

    public CorrectionService(SessionRepository sessions, SessionReportService reports, SessionCorrectionRepository corrections,
                             EvidenceService evidence, MetricsService metrics, ApplicationEventPublisher events) {
        this.sessions = sessions;
        this.reports = reports;
        this.corrections = corrections;
        this.evidence = evidence;
        this.metrics = metrics;
        this.events = events;
    }

    /** 전체를 바꾼다. 비우면 원래 결과로 돌아간다. */
    @Transactional
    public Applied replace(Long householdId, Long sessionId, Long petId, List<Correction> items) {
        sessions.lock(sessionId, householdId); // 지정, 재분석과 겹치지 않게 잠근 뒤에 읽는다
        SessionReportService.Loaded l = reports.load(householdId, sessionId, petId);
        Session s = l.session();
        SessionMetrics old = l.metrics();
        List<Correction> next = Corrections.valid(items, old.getDurationSec());
        if (next.size() != items.size()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "고칠 구간은 영상 길이 안에서 서로 겹치지 않게 " + Corrections.MAX + "개까지 넣을 수 있습니다.");
        }
        Score before = Score.of(old);
        if (next.equals(corrections.of(sessionId, old.getPetId()))) return new Applied(next, before, before);
        corrections.deleteBySessionIdAndPetId(sessionId, old.getPetId());
        corrections.saveAll(next.stream().map(c -> new SessionCorrection(sessionId, old.getPetId(), c)).toList());
        corrections.flush();
        SessionMetrics now = metrics.corrected(s, old, evidence.original(s, old.getPetId()));
        events.publishEvent(EventStream.SessionChanged.of(s)); // 가족이 열어 둔 화면도 새 점수를 읽는다
        return new Applied(next, before, Score.of(now));
    }
}
