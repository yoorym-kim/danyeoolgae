package com.danyeoolgae.service;

import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.service.analysis.AnxietyScorer;

import com.danyeoolgae.repository.SessionCorrectionRepository;
import com.danyeoolgae.repository.SessionMetricsRepository;
import com.danyeoolgae.service.analysis.Corrections;
import com.danyeoolgae.service.analysis.Features;
import com.danyeoolgae.service.analysis.HabitScorer;
import com.danyeoolgae.service.analysis.HabitScorer.Habits;
import com.danyeoolgae.service.analysis.MetricsCalculator;
import com.danyeoolgae.service.analysis.Tracks;

import com.danyeoolgae.service.NotificationService;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.SessionPetRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MetricsService {
    /** 이 표준편차 이상 벗어나면 이탈 알림(제안값). */
    static final double DEVIATION_Z = 2.0;
    private static final Logger log = LoggerFactory.getLogger(MetricsService.class);

    private final SessionMetricsRepository repo;
    private final SessionPetRepository sessionPets;
    private final ObjectMapper om;
    private final SessionCorrectionRepository corrections;
    private final NotificationService notifications;
    private final PetRepository pets;

    public MetricsService(SessionMetricsRepository repo, SessionPetRepository sessionPets, ObjectMapper om,
                          NotificationService notifications, SessionCorrectionRepository corrections, PetRepository pets) {
        this.pets = pets;
        this.corrections = corrections;
        this.notifications = notifications;
        this.repo = repo;
        this.sessionPets = sessionPets;
        this.om = om;
    }

    /**
     * 분석 결과를 받은 트랜잭션 안에서 호출한다. 여러 마리 세션은 누구 기록인지 알 수 없으므로
     * 계산하지 않고, 보호자가 지정하면 {@link #compute}로 아이별로 계산한다.
     * 트랙이 하나도 없으면 지정할 것이 없으므로 아이마다 점수 없는 UNKNOWN 행을 저장한다.
     */
    public void computeAndStore(Session session, JsonNode result, int durationSec) {
        var pets = sessionPets.findBySessionIdIn(List.of(session.getId()));
        if (pets.size() == 1) {
            compute(session, pets.get(0).getPetId(), result, durationSec);
        } else if (Tracks.summarize(result).isEmpty()) {
            JsonNode nothing = Tracks.merge(result, Set.of());
            pets.forEach(p -> compute(session, p.getPetId(), nothing, durationSec));
        }
    }

    /** 한 아이의 결과(트랙 하나로 합친 것)에 보호자가 고친 구간을 덧씌워 지표를 저장한다. 이미 있으면 건너뛴다. */
    public void compute(Session session, Long petId, JsonNode result, int durationSec) {
        if (!repo.existsBySessionIdAndPetId(session.getId(), petId)) compute(session, petId, result, durationSec, true);
    }

    /** 이 외출의 지표를 지우고, 지표가 있던 아이들을 돌려준다. 새 지표를 저장한 뒤 {@link #rescoreLater}에 넘긴다. */
    public Set<Long> clear(Session session) {
        Set<Long> pets = new TreeSet<>();
        repo.findBySessionId(session.getId()).forEach(m -> pets.add(m.getPetId()));
        repo.deleteBySessionId(session.getId());
        return pets;
    }

    /**
     * 이 외출의 지표가 생기거나 바뀌거나 없어진 뒤에 부른다. 분석이 외출 순서대로 끝나지 않거나 앞 외출의 아이를 나중에 지정하면
     * 뒤 외출은 그 기록을 빼고 점수를 매긴 상태이므로, 학습 중 여부와 점수를 다시 매긴다.
     */
    public void rescoreLater(Session session, Set<Long> before) {
        Set<Long> pets = new TreeSet<>(before);
        repo.findBySessionId(session.getId()).forEach(m -> pets.add(m.getPetId()));
        pets.forEach(pet -> rescore(pet, session.getStartedAt(), true));
    }

    /** 앞선 기록 수와 '학습 중' 표시가 어긋난 아이의 점수를 처음부터 다시 매긴다. */
    // 뒤 외출을 다시 매기지 않던 때의 기록을 서버가 뜰 때 고친다. 고칠 것이 없으면 아무것도 바꾸지 않는다.
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void repair() {
        List<Long> pets = repo.petsWithWrongLearning(AnxietyScorer.MIN_BASELINE_SESSIONS);
        pets.forEach(pet -> rescore(pet, LocalDateTime.of(1970, 1, 1, 0, 0), false));
        if (!pets.isEmpty()) log.info("학습 중 표시가 어긋난 반려동물 {}마리의 점수를 다시 매김", pets.size());
    }

    /**
     * 고친 구간이 바뀐 외출의 지표를 다시 계산하고, 이 아이의 뒤 외출 점수도 다시 매긴다. 이탈 알림은 보내지 않는다.
     * 행을 새로 만들므로, 그사이 만들던 쉬운 설명은 저장되지 않고 버려진다.
     */
    public SessionMetrics corrected(Session session, SessionMetrics old, JsonNode result) {
        repo.deleteBySessionIdAndPetId(session.getId(), old.getPetId());
        SessionMetrics m = compute(session, old.getPetId(), result, old.getDurationSec(), false);
        rescore(old.getPetId(), session.getStartedAt(), true);
        return m;
    }

    private SessionMetrics compute(Session session, Long petId, JsonNode original, int durationSec, boolean notify) {
        JsonNode result = Corrections.apply(original, corrections.of(session.getId(), petId), durationSec);
        String species = species(petId);
        Features f = MetricsCalculator.compute(result, durationSec, species);
        int visible = MetricsCalculator.visibleSec(result, durationSec);
        String zoneJson = json(f.zoneStaySec());
        if (!MetricsCalculator.hasData(result)) {
            // 행동이 하나도 인식되지 않으면 점수를 꾸며내지 않는다
            return repo.save(new SessionMetrics(session.getId(), petId, f, visible, null, "UNKNOWN", false, null, zoneJson));
        }
        if (MetricsCalculator.CAT.equals(species)) {
            // 고양이는 일반 기준값이 없어 평소를 알기 전에는 점수를 내지 않고, 알림도 아직 보내지 않는다
            Habits h = HabitScorer.measure(result, durationSec);
            SessionMetrics saved = repo.save(new SessionMetrics(session.getId(), petId, f, visible, null, "UNKNOWN", h != null, null, zoneJson)
                .withHabits(h == null ? null : json(h)));
            rescoreHabits(petId);
            return saved;
        }
        List<SessionMetrics> prev = repo.earlier(petId, session.getStartedAt(), session.getId());
        AnxietyScorer.Baseline baseline = AnxietyScorer.baselineOf(prev.stream().map(m -> m.toFeatures(Map.of())).toList());
        boolean learning = baseline == null;
        AnxietyScorer.Score score = AnxietyScorer.score(f, learning ? AnxietyScorer.GENERAL : baseline);
        SessionMetrics saved = repo.save(new SessionMetrics(session.getId(), petId, f, visible, score.index(), score.grade(), learning,
            learning ? null : json(AnxietyScorer.asMap(baseline)), zoneJson));
        if (notify && !learning) {
            // 학습 기간에는 이탈 알림을 보내지 않는다. 가장 크게 벗어난 지표가 기준 이상일 때만 알린다.
            AnxietyScorer.zScores(f, baseline).entrySet().stream().max(Map.Entry.comparingByValue())
                .filter(e -> e.getValue() >= DEVIATION_Z)
                .ifPresent(e -> notifications.baselineDeviation(session.getHouseholdId(), session.getId(), petId, e.getKey(), e.getValue()));
        }
        return saved;
    }

    /**
     * 외출 하나의 시작 시각을 before에서 after로 옮긴 뒤에 부른다. 그 사이에 이 아이의 다른 외출이 있으면 순서가 바뀐 것이므로,
     * 앞선 시각부터 차례로 점수를 다시 매긴다. 지표 자체는 영상에서 나온 값이라 그대로다.
     */
    public boolean reordered(SessionMetrics moved, LocalDateTime before, LocalDateTime after) {
        if (moved.getHabitJson() != null) return rescoreHabits(moved.getPetId());
        if (moved.getAnxietyIndex() == null) return false;
        LocalDateTime from = before.isBefore(after) ? before : after, to = before.isBefore(after) ? after : before;
        if (repo.countBetween(moved.getPetId(), moved.getSessionId(), from, to) == 0) return false;
        rescore(moved.getPetId(), from, false);
        return true;
    }

    /** @param firstChanged 첫 외출의 지표가 바뀌었다. 바로 뒤 외출의 쉬운 설명은 점수가 그대로여도 옛 점수와 비교한 것이라 함께 지운다. */
    private void rescore(Long petId, LocalDateTime from, boolean firstChanged) {
        if (MetricsCalculator.CAT.equals(species(petId))) {
            rescoreHabits(petId);
            return;
        }
        List<Features> past = new ArrayList<>();
        repo.earlierThan(petId, from).forEach(m -> past.add(m.toFeatures(Map.of())));
        boolean first = firstChanged, previousChanged = firstChanged;
        for (SessionMetrics m : repo.scoredFrom(petId, from)) {
            Features f = m.toFeatures(Map.of());
            AnxietyScorer.Baseline baseline = AnxietyScorer.baselineOf(past);
            AnxietyScorer.Score score = AnxietyScorer.score(f, baseline == null ? AnxietyScorer.GENERAL : baseline);
            boolean changed = m.rescore(score.index(), score.grade(), baseline == null, baseline == null ? null : json(AnxietyScorer.asMap(baseline)));
            if (previousChanged) m.forgetNarrative();
            previousChanged = changed || first;
            first = false;
            past.add(0, f); // earlier()와 같이 최신순
        }
    }

    private String species(Long petId) { return pets.findById(petId).map(Pet::getSpecies).orElse(MetricsCalculator.DOG); }

    /** 고양이의 점수를 첫 외출부터 다시 매긴다. 바뀐 것이 있으면 true. */
    private boolean rescoreHabits(Long petId) {
        List<Habits> past = new ArrayList<>();
        boolean changed = false;
        for (SessionMetrics m : repo.withHabits(petId)) {
            Habits h = habits(m);
            HabitScorer.Result r = HabitScorer.score(h, past);
            changed |= m.rescore(r.index(), r.grade(), r.index() == null, r.index() == null ? null : json(r.baseline()));
            past.add(0, h);
        }
        return changed;
    }

    /** 고양이의 습관 값. 없으면 null. */
    public Habits habits(SessionMetrics m) {
        try {
            return m.getHabitJson() == null ? null : om.readValue(m.getHabitJson(), Habits.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public Map<String, Integer> zoneStay(SessionMetrics m) {
        try {
            return om.readValue(m.getZoneStayJson(), new TypeReference<LinkedHashMap<String, Integer>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String json(Object o) {
        try {
            return om.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
