package com.danyeoolgae.service;

import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.repository.SessionRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

/** R007 다음 외출 제안. 리포트와 아이 화면이 같은 규칙을 쓴다. */
@Service
public class SuggestionService {
    /** 이만큼 기록이 쌓이기 전에는 기준선이 없어 늘리라고 하지 않는다. */
    static final int LEARNING = 3;
    static final int MAX_MINUTES = 720;

    private final SessionMetricsRepository metrics;
    private final SessionRepository sessions;
    private final PetRepository pets;

    public SuggestionService(SessionMetricsRepository metrics, SessionRepository sessions, PetRepository pets) {
        this.metrics = metrics;
        this.sessions = sessions;
        this.pets = pets;
    }

    /** minutes는 제안하는 외출 시간. 제안할 수 없으면 null. */
    public record Suggestion(String type, Integer minutes, String text) {}

    /** 점수가 있는 가장 최근 외출로 만든 제안. 기록이 모자라면 비어 있다. */
    public Optional<Suggestion> next(Long petId) {
        List<SessionMetrics> recent = metrics.latest(petId, Limit.of(LEARNING));
        if (recent.size() < LEARNING) return Optional.empty();
        SessionMetrics last = recent.get(0);
        return Optional.of(after(last, sessions.findById(last.getSessionId()).orElseThrow().getStartedAt()));
    }

    /** 이 외출까지의 기록으로 만든 제안. 안정이 이어지면 조금 늘리고, 불안이면 직전 단계로, 그 외는 같은 길이. */
    public Suggestion after(SessionMetrics m, LocalDateTime startedAt) {
        if ("UNKNOWN".equals(m.getGrade())) {
            return new Suggestion("NONE", null, "행동이 충분히 인식되지 않아 제안을 드리기 어려워요. 영상의 각도와 밝기를 확인해 주세요.");
        }
        Pet pet = pets.findById(m.getPetId()).orElseThrow();
        List<SessionMetrics> before = metrics.earlier(m.getPetId(), startedAt, m.getSessionId());
        int minutes = minutes(m);
        if ("ANXIOUS".equals(m.getGrade())) {
            // 직전 단계: 이번보다 짧으면서 안정이었던 가장 최근 외출. 없으면 한 단계만큼 줄인다.
            int back = before.stream().filter(p -> "STABLE".equals(p.getGrade()) && minutes(p) < minutes)
                .findFirst().map(SuggestionService::minutes).orElse(Math.max(1, minutes - pet.getRuleIncreaseMinutes()));
            return new Suggestion("STEP_BACK", back, "불안 신호가 컸어요. 직전 단계의 외출 시간으로 돌아가 보세요.");
        }
        int streak = "STABLE".equals(m.getGrade())
            ? 1 + (int) before.stream().takeWhile(p -> "STABLE".equals(p.getGrade())).count() : 0;
        if (streak >= pet.getRuleSuccess() && before.size() + 1 >= LEARNING) {
            return new Suggestion("EXTEND", Math.min(MAX_MINUTES, minutes + pet.getRuleIncreaseMinutes()),
                "안정 상태가 " + streak + "회 이어졌습니다. 외출 시간을 조금 늘려볼 수 있어요.");
        }
        return new Suggestion("KEEP", minutes, "같은 길이로 한 번 더 해 보세요.");
    }

    private static int minutes(SessionMetrics m) {
        return Math.max(1, m.getDurationSec() / 60);
    }
}
