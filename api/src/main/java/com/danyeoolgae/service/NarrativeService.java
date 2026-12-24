package com.danyeoolgae.service;

import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.infra.ai.ReportWriter;
import com.danyeoolgae.repository.SessionMetricsRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * R009 리포트를 쉬운 문장으로 옮긴다(이슈 54). 보호자가 누를 때 한 번 만들어 저장하고 다시 쓴다.
 * 이름과 구역 이름은 기호로 바꿔 보내고, 돌아온 문장에서 되돌린다.
 */
@Service
public class NarrativeService {
    /** 비용이 예상 밖으로 늘지 않게 하는 하루 한도(제안값). 서버가 한 대라 메모리에서 센다. */
    static final int DAILY_PER_HOUSEHOLD = 10, DAILY_TOTAL = 100;
    static final int MAX_LENGTH = 500;
    private static final String PET = "{아이}";
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final Pattern SYMBOL = Pattern.compile("\\{[^{}]*}");
    private static final Pattern FORBIDDEN = Pattern.compile("진단|치료|처방|투약|복용|약물|약을|질병|질환|증후군|분리\\s*불안|우울증");
    private static final Logger log = LoggerFactory.getLogger(NarrativeService.class);

    private final ReportWriter writer;
    private final SessionMetricsRepository metrics;
    private final Clock clock;
    private final Map<Long, Integer> used = new HashMap<>();
    private int usedTotal;
    private LocalDate day;

    public NarrativeService(ReportWriter writer, SessionMetricsRepository metrics, Clock clock) {
        this.writer = writer;
        this.metrics = metrics;
        this.clock = clock;
    }

    /** 문장으로 옮길 값. 이전 외출이 없으면 previousIndex와 indexDelta는 null. */
    public record Facts(String petName, Map<String, Integer> zoneStay, Integer previousIndex, Integer indexDelta,
                        Map<String, String> zoneChanges, String suggestion) {}

    /** 행동을 인식하지 못한 기록은 설명할 값이 없다. */
    public boolean available(SessionMetrics m) { return writer.enabled() && m.getAnxietyIndex() != null; }

    /** 이미 만들었으면 저장된 문장을 준다. API를 부르는 동안 DB 연결을 잡지 않도록 트랜잭션을 걸지 않는다. */
    public String create(SessionMetrics m, Long householdId, Facts facts) {
        if (m.getNarrative() != null) return m.getNarrative();
        if (!available(m)) {
            throw new ApiException(HttpStatus.CONFLICT, "NARRATIVE_UNAVAILABLE", "이 기록은 설명을 만들 수 없습니다.");
        }
        Map<String, String> names = new LinkedHashMap<>();
        names.put(PET, facts.petName());
        for (String zone : facts.zoneStay().keySet()) names.put("{구역" + names.size() + "}", zone);
        String input = describe(m, facts, names);
        for (int attempt = 1; attempt <= 2; attempt++) {
            count(householdId);
            String text;
            try {
                text = writer.write(input);
            } catch (ReportWriter.ReportWriterException e) {
                log.warn("세션 {} 설명을 만들지 못함: {}", m.getSessionId(), e.getMessage());
                break;
            }
            String problem = problem(text, input, names.keySet());
            if (problem == null) {
                String restored = restore(text, names);
                metrics.saveNarrative(m.getId(), restored);
                return restored;
            }
            log.warn("세션 {} 설명을 버림({}번째): {}", m.getSessionId(), attempt, problem);
        }
        throw new ApiException(HttpStatus.BAD_GATEWAY, "NARRATIVE_FAILED", "설명을 만들지 못했습니다. 잠시 뒤 다시 시도해 주세요.");
    }

    private synchronized void count(Long householdId) {
        LocalDate today = LocalDate.now(clock.withZone(com.danyeoolgae.config.TimeConfig.KOREA));
        if (!today.equals(day)) {
            day = today;
            used.clear();
            usedTotal = 0;
        }
        if (usedTotal >= DAILY_TOTAL || used.getOrDefault(householdId, 0) >= DAILY_PER_HOUSEHOLD) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "NARRATIVE_LIMIT", "오늘 만들 수 있는 설명을 모두 썼습니다. 내일 다시 시도해 주세요.");
        }
        usedTotal++;
        used.merge(householdId, 1, Integer::sum);
    }

    private static String describe(SessionMetrics m, Facts f, Map<String, String> names) {
        Map<String, String> symbols = new HashMap<>();
        names.forEach((symbol, name) -> { if (!symbol.equals(PET)) symbols.put(name, symbol); });
        List<String> lines = new ArrayList<>();
        lines.add("이름: " + PET);
        lines.add("등급: " + switch (m.getGrade()) { case "STABLE" -> "안정"; case "MILD" -> "경미"; default -> "불안"; });
        lines.add("불안지수: " + m.getAnxietyIndex() + "점" + (m.isLearning() ? " (잠정)" : ""));
        lines.add("영상 길이: " + time(m.getDurationSec()));
        if (m.getVisibleSec() != null) lines.add("아이가 화면에 보인 시간: " + time(m.getVisibleSec()));
        lines.add("안정까지 걸린 시간: " + (m.getCalmAfterSec() == null ? "안정된 구간 없음" : m.getCalmAfterSec() == 0 ? "처음부터 안정" : time(m.getCalmAfterSec())));
        lines.add("불안 신호가 처음 보인 시점: " + (m.getAnxietyOnsetSec() == null ? "신호 없음" : m.getAnxietyOnsetSec() == 0 ? "영상 시작부터" : "영상 시작 후 " + time(m.getAnxietyOnsetSec())));
        lines.add("서성임: " + (m.getPacingScore() > 0 ? "있음" : "없음"));
        f.zoneStay().forEach((zone, sec) -> { if (sec > 0) lines.add(symbols.get(zone) + "에 머문 시간: " + time(sec)); });
        if (f.previousIndex() != null) {
            lines.add("이전 외출의 불안지수: " + f.previousIndex() + "점");
            int delta = f.indexDelta();
            lines.add("이전 외출과의 차이: " + (delta == 0 ? "같음" : Math.abs(delta) + "점 " + (delta > 0 ? "높아짐" : "낮아짐")));
            f.zoneChanges().forEach((zone, note) -> lines.add("이전 외출과 비교한 " + symbols.get(zone) + ": " + note));
        }
        lines.add("다음 외출 제안: " + f.suggestion());
        return String.join("\n", lines);
    }

    /** 쓸 수 없는 문장이면 이유를, 괜찮으면 null을 돌려준다. */
    static String problem(String text, String input, Set<String> symbols) {
        if (text == null || text.isBlank()) return "빈 문장";
        if (text.length() > MAX_LENGTH) return "너무 긺";
        Matcher symbol = SYMBOL.matcher(text);
        while (symbol.find()) if (!symbols.contains(symbol.group())) return "모르는 이름";
        String plain = SYMBOL.matcher(text).replaceAll("");
        if (plain.contains("{") || plain.contains("}")) return "모르는 이름";
        Set<String> given = new HashSet<>();
        Matcher known = NUMBER.matcher(SYMBOL.matcher(input).replaceAll(""));
        while (known.find()) given.add(known.group());
        Matcher number = NUMBER.matcher(plain);
        while (number.find()) if (!given.contains(number.group())) return "입력에 없는 숫자";
        return FORBIDDEN.matcher(plain).find() ? "쓰지 않는 표현" : null;
    }

    /** 기호를 이름으로 되돌리고 뒤에 붙은 조사를 받침에 맞춘다. */
    static String restore(String text, Map<String, String> names) {
        Matcher m = Pattern.compile("(\\{[^{}]*})(으로|은|는|이|가|을|를|과|와|로)?(?![가-힣])|(\\{[^{}]*})").matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String name = names.get(m.group(1) != null ? m.group(1) : m.group(3));
            m.appendReplacement(out, Matcher.quoteReplacement(name + particle(name, m.group(2))));
        }
        return m.appendTail(out).toString();
    }

    private static String particle(String name, String given) {
        if (given == null) return "";
        char last = name.charAt(name.length() - 1);
        int tail = last >= '가' && last <= '힣' ? (last - '가') % 28 : 0;
        boolean closed = tail != 0;
        return switch (given) {
            case "은", "는" -> closed ? "은" : "는";
            case "이", "가" -> closed ? "이" : "가";
            case "을", "를" -> closed ? "을" : "를";
            case "과", "와" -> closed ? "과" : "와";
            default -> closed && tail != 8 ? "으로" : "로"; // ㄹ 받침은 '로'
        };
    }

    private static String time(int sec) {
        int h = sec / 3600, min = sec % 3600 / 60, s = sec % 60;
        String out = (h > 0 ? h + "시간 " : "") + (min > 0 ? min + "분 " : "") + (s > 0 ? s + "초" : "");
        return out.isBlank() ? "0초" : out.strip();
    }
}
