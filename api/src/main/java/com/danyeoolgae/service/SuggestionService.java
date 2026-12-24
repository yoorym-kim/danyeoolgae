package com.danyeoolgae.service;

import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.repository.SessionRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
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
    /** 준비할 일을 고르는 기준(제안값). 이르다고 보는 시각(초), 문 앞 비율, 서성임 */
    static final int EARLY_SEC = 600;
    static final double LONG_DOOR = 0.3, MUCH_PACING = 0.3;

    private final SessionMetricsRepository metrics;
    private final SessionRepository sessions;
    private final PetRepository pets;

    public SuggestionService(SessionMetricsRepository metrics, SessionRepository sessions, PetRepository pets) {
        this.metrics = metrics;
        this.sessions = sessions;
        this.pets = pets;
    }

    /** minutes는 제안하는 외출 시간. 제안할 수 없으면 null. */
    public record Suggestion(String type, Integer minutes, String text, List<String> steps) {}

    /** 점수가 있는 가장 최근 외출로 만든 제안. 기록이 모자라면 비어 있다. */
    public Optional<Suggestion> next(Long petId) {
        List<SessionMetrics> recent = metrics.latest(petId, Limit.of(LEARNING));
        if (recent.size() < LEARNING) return Optional.empty();
        SessionMetrics last = recent.get(0);
        return Optional.of(after(last, sessions.findById(last.getSessionId()).orElseThrow().getStartedAt()));
    }

    /** 이 외출까지의 기록으로 만든 제안. 안정이 이어지면 조금 늘리고, 불안이면 직전 단계로, 그 외는 같은 길이. */
    public Suggestion after(SessionMetrics m, LocalDateTime startedAt) {
        if (m.getHabitJson() != null && m.getAnxietyIndex() == null) {
            return new Suggestion("NONE", null, "아직 평소 모습을 알아가는 중이라 제안을 드리기 어려워요.",
                List.of("비슷한 길이의 외출이 " + LEARNING + "회 쌓이면 그다음 기록부터 평소와 비교해 드려요.", "카메라를 같은 자리에 두고 찍어 주세요."));
        }
        if ("UNKNOWN".equals(m.getGrade())) {
            return new Suggestion("NONE", null, "행동이 충분히 인식되지 않아 제안을 드리기 어려워요. 영상의 각도와 밝기를 확인해 주세요.",
                List.of("아이가 자주 머무는 곳이 화면 가운데에 오게 카메라를 옮겨 주세요.", "커튼이나 조명으로 화면이 너무 어둡거나 역광이 되지 않게 해 주세요.", "나가기 전에 짧게 찍어 아이가 잘 보이는지 확인해 주세요."));
        }
        Pet pet = pets.findById(m.getPetId()).orElseThrow();
        List<SessionMetrics> before = metrics.earlier(m.getPetId(), startedAt, m.getSessionId());
        int minutes = minutes(m);
        if ("ANXIOUS".equals(m.getGrade())) {
            // 직전 단계: 이번보다 짧으면서 안정이었던 가장 최근 외출. 없으면 한 단계만큼 줄인다.
            int back = before.stream().filter(p -> "STABLE".equals(p.getGrade()) && minutes(p) < minutes)
                .findFirst().map(SuggestionService::minutes).orElse(Math.max(1, minutes - pet.getRuleIncreaseMinutes()));
            return new Suggestion("STEP_BACK", back, "불안 신호가 컸어요. 직전 단계의 외출 시간으로 돌아가 보세요.",
                steps(m, "다음 외출은 " + back + "분쯤으로 짧게 잡아 보세요.", "짧은 외출에서 안정이 이어지면 그때 다시 조금씩 늘려 보세요."));
        }
        int streak = "STABLE".equals(m.getGrade())
            ? 1 + (int) before.stream().takeWhile(p -> "STABLE".equals(p.getGrade())).count() : 0;
        if (streak >= pet.getRuleSuccess() && before.size() + 1 >= LEARNING) {
            int longer = Math.min(MAX_MINUTES, minutes + pet.getRuleIncreaseMinutes());
            return new Suggestion("EXTEND", longer, "안정 상태가 " + streak + "회 이어졌어요. 외출 시간을 조금 늘려 볼 수 있어요.",
                steps(m, "다음 외출은 " + longer + "분쯤으로 잡아 보세요.", "늘린 뒤에 불안 신호가 커지면 이번 길이(" + minutes + "분)로 돌아가면 돼요."));
        }
        // 고양이는 평소 기록이 쌓인 뒤에만 점수가 나온다
        int records = m.getHabitJson() != null ? LEARNING : before.size() + 1;
        return new Suggestion("KEEP", minutes, "같은 길이로 한 번 더 해 보세요.",
            steps(m, "다음 외출도 " + minutes + "분쯤으로 해 보세요.", records < LEARNING
                ? "기록이 " + LEARNING + "회 쌓이면 이 아이의 평소와 비교해 드려요. 지금은 " + records + "회예요."
                : "안정이 " + pet.getRuleSuccess() + "회 이어지면 " + pet.getRuleIncreaseMinutes() + "분 늘려 볼 수 있어요. 지금은 " + streak + "회 이어졌어요."));
    }

    /** 외출 시간 다음에, 이번 기록에서 두드러진 모습에 맞는 준비를 두 가지까지 덧붙인다. */
    private static List<String> steps(SessionMetrics m, String length, String after) {
        List<String> prepare = new ArrayList<>();
        // 아래 세 가지는 강아지의 불안 신호에 맞춘 준비다
        if (m.getHabitJson() != null) {
            return List.of(length, "숨는 곳과 높은 자리, 물, 화장실을 평소대로 쓸 수 있게 두세요.", after, "카메라를 같은 자리에 두고 찍으면 이번 기록과 비교하기 쉬워요.");
        }
        if (m.getAnxietyOnsetSec() != null && m.getAnxietyOnsetSec() < EARLY_SEC) {
            prepare.add("나간 지 얼마 안 돼 불안 신호가 보였어요. 나갈 준비는 조용히 하고 인사는 짧게 해 보세요.");
        }
        if (m.getDoorZoneRatio() >= LONG_DOOR) prepare.add("문 앞에 오래 머물렀어요. 문에서 떨어진 곳에 좋아하는 담요와 쉴 자리를 마련해 주세요.");
        if (m.getPacingScore() >= MUCH_PACING) prepare.add("서성인 시간이 길었어요. 나가기 전에 산책이나 놀이로 움직일 시간을 주세요.");
        if (prepare.isEmpty()) prepare.add("이번에 편안했던 환경을 그대로 유지해 주세요. 물과 좋아하는 장난감도 챙겨 주세요.");
        List<String> steps = new ArrayList<>(List.of(length));
        steps.addAll(prepare.subList(0, Math.min(2, prepare.size())));
        steps.add(after);
        steps.add("카메라를 같은 자리에 두고 찍으면 이번 기록과 비교하기 쉬워요.");
        return steps;
    }

    private static int minutes(SessionMetrics m) {
        return Math.max(1, m.getDurationSec() / 60);
    }
}
