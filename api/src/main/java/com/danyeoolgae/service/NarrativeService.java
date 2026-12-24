package com.danyeoolgae.service;

import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.infra.ai.AiException;
import com.danyeoolgae.infra.ai.ReportWriter;
import com.danyeoolgae.repository.SessionMetricsRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.function.UnaryOperator;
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
    /** 하루 한도(제안값). 다시 만드는 것까지 센다. */
    static final int DAILY_PER_HOUSEHOLD = 10, DAILY_TOTAL = 100;
    static final int MAX_LENGTH = 500;
    static final String PET = "{아이}";
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    /** 숫자만 보면 "4주차"의 4가 "4회"를, "5분"의 5가 "5초"를 통과시킨다. 단위까지 같아야 한다. */
    private static final Pattern COUNTED = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(주차|주|회|점|시간|분|초)");
    private static final Pattern SYMBOL = Pattern.compile("\\{[^{}]*}");
    private static final Pattern FORBIDDEN = Pattern.compile("진단|치료|처방|투약|복용|약물|약을|질병|질환|증후군|분리\\s*불안|우울증");
    private static final Pattern GRADE = Pattern.compile("등급[은이]?\\s*['\"‘“]?(안정|경미|불안)|(안정|경미|불안)['\"’”]?\\s*등급");
    private static final String UP = "높아|높았|높은|높습|높고|올라|올랐|오르|오른|늘어|늘었|길어|길었|늦어|늦었|늦게|늦은";
    private static final String DOWN = "낮아|낮았|낮은|낮습|낮고|내려|내렸|떨어|줄어|줄었|짧아|짧았|빨라|빨랐|빠르|빨리|일찍";
    private static final Pattern RISE = Pattern.compile(UP), FALL = Pattern.compile(DOWN);
    private static final Pattern CHANGED = Pattern.compile("(\\d+)\\s*(점|분|초)\\s*(?:정도|가량|쯤|만큼)?\\s*더?\\s*(?:(" + UP + ")|(" + DOWN + "))");
    private static final Pattern FROM_TO = Pattern.compile("(\\d+)점에서\\s*(\\d+)점(?:으로|까지)?\\s*(?:(" + UP + ")|(" + DOWN + "))");
    private static final Logger log = LoggerFactory.getLogger(NarrativeService.class);

    private final ReportWriter writer;
    private final SessionMetricsRepository metrics;
    private final DailyLimit limit;

    public NarrativeService(ReportWriter writer, SessionMetricsRepository metrics, Clock clock) {
        this.writer = writer;
        this.metrics = metrics;
        this.limit = new DailyLimit(DAILY_PER_HOUSEHOLD, DAILY_TOTAL, clock);
    }

    /** 문장으로 옮길 값. 이전 외출이 없으면 previousIndex와 indexDelta는 null. */
    public record Facts(String petName, Map<String, Integer> zoneStay, Integer previousIndex, Integer indexDelta,
                        Map<String, String> zoneChanges, String suggestion) {}

    /** 행동을 인식하지 못한 기록은 설명할 값이 없다. 고양이의 값은 아직 문장으로 옮기는 규칙이 없다. */
    public boolean available(SessionMetrics m) { return writer.enabled() && m.getAnxietyIndex() != null && m.getHabitJson() == null; }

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
        String text = generate(householdId, input, names, writer::write, (reply, given) -> misjudged(reply, m.getGrade(), facts.indexDelta()), "세션 " + m.getSessionId());
        metrics.saveNarrative(m.getId(), text);
        return text;
    }

    public boolean enabled() { return writer.enabled(); }

    /** E001 기간 리포트를 전문가가 빨리 읽도록 요약한다. 저장은 부른 쪽이 한다. */
    public String summarize(Long reportId, Long householdId, String petName, List<ProgressService.ProgressPoint> trend) {
        if (!writer.enabled()) throw new ApiException(HttpStatus.CONFLICT, "NARRATIVE_UNAVAILABLE", "지금은 요약을 만들 수 없습니다.");
        return generate(householdId, describePeriod(trend), Map.of(PET, petName), writer::writePeriod, (reply, given) -> null, "기간 리포트 " + reportId);
    }

    /** 문장을 받아 검사하고 이름을 되돌린다. 쓸 수 없으면 한 번 더 받아 본다. */
    private String generate(Long householdId, String input, Map<String, String> names, UnaryOperator<String> write,
                            BinaryOperator<String> check, String what) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            if (!limit.take(householdId)) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "NARRATIVE_LIMIT", "오늘 만들 수 있는 설명을 모두 썼습니다. 내일 다시 시도해 주세요.");
            }
            String text;
            try {
                text = write.apply(input);
            } catch (AiException e) {
                log.warn("{} 설명을 만들지 못함: {}", what, e.getMessage());
                break;
            }
            String problem = problem(text, input, names.keySet());
            if (problem == null) problem = miscounted(text, input);
            if (problem == null) problem = reversed(text, input);
            if (problem == null) problem = check.apply(text, input);
            if (problem == null) return restore(text, names);
            log.warn("{} 설명을 버림({}번째): {}", what, attempt, problem);
        }
        throw new ApiException(HttpStatus.BAD_GATEWAY, "NARRATIVE_FAILED", "설명을 만들지 못했습니다. 잠시 뒤 다시 시도해 주세요.");
    }

    /** 입력에 없는 "숫자+단위"가 있으면 이유를 돌려준다. */
    static String miscounted(String text, String input) {
        Set<String> given = new HashSet<>();
        Matcher known = COUNTED.matcher(input);
        while (known.find()) given.add(known.group(1) + known.group(2));
        Matcher used = COUNTED.matcher(text);
        while (used.find()) if (!given.contains(used.group(1) + used.group(2))) return "입력에 없는 값";
        return null;
    }

    /** 달라진 값은 입력과 같은데 높아지고 낮아진 방향이 거꾸로면 이유를 돌려준다. */
    static String reversed(String text, String input) {
        Set<String> given = new HashSet<>();
        Matcher known = CHANGED.matcher(input);
        while (known.find()) given.add(known.group(1) + known.group(2) + (known.group(3) != null));
        Matcher used = CHANGED.matcher(text);
        while (used.find()) {
            String value = used.group(1) + used.group(2);
            boolean up = used.group(3) != null;
            if (given.contains(value + !up) && !given.contains(value + up)) return "거꾸로 쓴 변화";
        }
        Matcher range = FROM_TO.matcher(text);
        while (range.find()) {
            if ((Integer.parseInt(range.group(2)) > Integer.parseInt(range.group(1))) != (range.group(3) != null)) return "거꾸로 쓴 변화";
        }
        return null;
    }

    /** 등급을 다르게 적었거나, 숫자 없이 이전 외출과 비교한 말이 실제 변화와 거꾸로면 이유를 돌려준다. */
    static String misjudged(String text, String grade, Integer delta) {
        Matcher named = GRADE.matcher(text);
        while (named.find()) {
            if (!(named.group(1) != null ? named.group(1) : named.group(2)).equals(gradeName(grade))) return "다른 등급";
        }
        if (delta == null) return null;
        for (String sentence : text.split("[.!?]")) {
            // "지난번에는 높았는데"처럼 지난 외출만 말한 것은 비교가 아니다
            if (!sentence.matches("(?s).*(이전|지난|저번).*(보다|비해|비교).*") || !sentence.contains("지수") && !sentence.contains("점수")) continue;
            boolean rise = RISE.matcher(sentence).find(), fall = FALL.matcher(sentence).find();
            // 둘 다 있으면 다른 것을 말한 것일 수 있어 버리지 않는다
            if (rise != fall && (rise ? delta <= 0 : delta >= 0)) return "거꾸로 쓴 변화";
        }
        return null;
    }

    private static String gradeName(String grade) {
        return switch (grade) { case "STABLE" -> "안정"; case "MILD" -> "경미"; default -> "불안"; };
    }

    /** 기록이 있는 주만 적고, 첫 주와 마지막 주의 차이는 여기서 계산해 넘긴다. 날짜는 보내지 않는다. */
    static String describePeriod(List<ProgressService.ProgressPoint> trend) {
        ProgressService.ProgressPoint first = trend.get(0), last = trend.get(trend.size() - 1);
        int sessions = trend.stream().mapToInt(ProgressService.ProgressPoint::sessions).sum();
        long stable = trend.stream().mapToLong(p -> Math.round(p.stableRatio() * p.sessions())).sum();
        List<String> lines = new ArrayList<>();
        lines.add("이름: " + PET);
        lines.add("기간: " + week(first, last) + "주");
        lines.add("기록: 모두 " + sessions + "회" + (sessions <= SuggestionService.LEARNING ? " (기록이 적음)" : ""));
        lines.add("안정으로 본 기록: " + sessions + "회 가운데 " + stable + "회");
        for (ProgressService.ProgressPoint p : trend) {
            lines.add(week(first, p) + "주차: 기록 " + p.sessions() + "회, 평균 불안지수 " + p.avgAnxietyIndex() + "점, 불안 신호가 처음 보인 시점 "
                + (p.avgAnxietyOnsetSec() == null ? "없음(신호가 보이지 않음)" : "평균 " + time(p.avgAnxietyOnsetSec())));
        }
        if (trend.size() > 1) {
            int delta = last.avgAnxietyIndex() - first.avgAnxietyIndex();
            lines.add("첫 주와 마지막 주의 평균 불안지수: " + first.avgAnxietyIndex() + "점에서 " + last.avgAnxietyIndex() + "점, "
                + (delta == 0 ? "같음" : Math.abs(delta) + "점 " + (delta > 0 ? "높아짐" : "낮아짐")));
            if (first.avgAnxietyOnsetSec() != null && last.avgAnxietyOnsetSec() != null) {
                int later = last.avgAnxietyOnsetSec() - first.avgAnxietyOnsetSec();
                lines.add("첫 주와 마지막 주의 불안 신호 시점: " + (later == 0 ? "같음" : time(Math.abs(later)) + (later > 0 ? " 늦어짐" : " 빨라짐")));
            }
        } else {
            lines.add("첫 주와 마지막 주의 비교: 기록이 한 주에만 있어 비교할 수 없음");
        }
        return String.join("\n", lines);
    }

    /** 첫 기록이 있는 주를 1로 센 주 번호. */
    private static long week(ProgressService.ProgressPoint first, ProgressService.ProgressPoint p) {
        return ChronoUnit.DAYS.between(day(first), day(p)) / 7 + 1;
    }

    private static LocalDate day(ProgressService.ProgressPoint p) { return p.weekStart() != null ? p.weekStart() : p.date(); }

    static String describe(SessionMetrics m, Facts f, Map<String, String> names) {
        Map<String, String> symbols = new HashMap<>();
        names.forEach((symbol, name) -> { if (!symbol.equals(PET)) symbols.put(name, symbol); });
        List<String> lines = new ArrayList<>();
        lines.add("이름: " + PET);
        lines.add("등급: " + gradeName(m.getGrade()));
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

    static String time(int sec) {
        int h = sec / 3600, min = sec % 3600 / 60, s = sec % 60;
        String out = (h > 0 ? h + "시간 " : "") + (min > 0 ? min + "분 " : "") + (s > 0 ? s + "초" : "");
        return out.isBlank() ? "0초" : out.strip();
    }
}
