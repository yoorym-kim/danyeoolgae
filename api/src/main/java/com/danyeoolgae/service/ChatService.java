package com.danyeoolgae.service;

import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.entity.Session;
import com.danyeoolgae.entity.SessionMetrics;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.infra.ai.AiException;
import com.danyeoolgae.infra.ai.ChatAssistant;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.SessionCorrectionRepository;
import com.danyeoolgae.service.analysis.Corrections;
import com.danyeoolgae.service.analysis.Corrections.Actual;
import com.danyeoolgae.service.analysis.Corrections.Correction;
import com.danyeoolgae.service.analysis.Evidence;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * R009 보호자의 말에서 고칠 구간을 찾아 제안한다. 제안만 하고 저장하지 않으며, 점수는 보호자가 확인한 뒤 {@link CorrectionService}가 계산한다.
 * 이름과 구역 이름은 기호로 바꿔 보내고, 돌아온 문장에서 되돌린다.
 */
@Service
public class ChatService {
    static final int DAILY_PER_HOUSEHOLD = 20, DAILY_TOTAL = 200;
    /** 보내는 시간순 상태의 수(제안값). 긴 영상은 오래 이어진 상태부터 고른다. */
    static final int MAX_SPANS = 120;
    private static final String ASK_TIME = "어느 시간이었는지 알기 어려워요. 영상에서 몇 분쯤이었는지 알려 주시겠어요?";
    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    public enum Role { USER, ASSISTANT }
    public record Turn(Role role, String text) {}
    public record Answer(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reply,
                         @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "고칠 구간 제안. 저장하지 않았다. 없으면 []") List<Correction> corrections) {}

    private final ChatAssistant assistant;
    private final SessionReportService reports;
    private final EvidenceService evidence;
    private final SessionCorrectionRepository corrections;
    private final PetRepository pets;
    private final ZoneService zones;
    private final ObjectMapper om;
    private final DailyLimit limit;

    public ChatService(ChatAssistant assistant, SessionReportService reports, EvidenceService evidence, SessionCorrectionRepository corrections,
                       PetRepository pets, ZoneService zones, ObjectMapper om, Clock clock) {
        this.assistant = assistant;
        this.reports = reports;
        this.evidence = evidence;
        this.corrections = corrections;
        this.pets = pets;
        this.zones = zones;
        this.om = om;
        this.limit = new DailyLimit(DAILY_PER_HOUSEHOLD, DAILY_TOTAL, clock);
    }

    /** 고양이의 값은 아직 문장으로 옮기는 규칙이 없다. */
    public boolean available(SessionMetrics m) { return assistant.enabled() && !reports.isCat(m); }

    /** API를 부르는 동안 DB 연결을 잡지 않도록 트랜잭션을 걸지 않는다. */
    public Answer answer(Session s, SessionMetrics m, String message, List<Turn> history) {
        if (!available(m)) throw new ApiException(HttpStatus.CONFLICT, "CHAT_UNAVAILABLE", "지금은 AI와 대화할 수 없습니다.");
        JsonNode result = evidence.corrected(s, m);
        NarrativeService.Facts facts = reports.facts(s, m);
        List<Evidence.Moment> moments = Evidence.pick(result);
        Map<String, String> names = names(s, m, facts, moments);
        String input = input(s, m, facts, result, moments, names, message, history);
        if (!limit.take(s.getHouseholdId())) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "CHAT_LIMIT", "오늘 할 수 있는 대화를 모두 썼습니다. 내일 다시 시도해 주세요.");
        }
        for (int attempt = 1; attempt <= 2; attempt++) {
            JsonNode answer;
            try {
                answer = om.readTree(assistant.answer(input));
            } catch (AiException e) {
                log.warn("세션 {} 대화에 답하지 못함: {}", m.getSessionId(), e.getMessage());
                break;
            } catch (JsonProcessingException e) {
                answer = om.nullNode();
            }
            List<Correction> given = read(answer);
            String problem = given == null ? "모양이 다름" : null;
            if (problem == null) {
                List<Correction> valid = Corrections.valid(given, m.getDurationSec());
                String reply = answer.path("reply").asText().strip();
                problem = NarrativeService.problem(reply, input + times(s, valid), names.keySet());
                if (problem == null && valid.size() < given.size()) {
                    // 틀린 구간은 버린다. 한 번 더 물어도 남은 것이 없으면 문장과 제안이 어긋나므로 시간을 되묻는다
                    if (attempt == 1) problem = "쓸 수 없는 구간";
                    else if (valid.isEmpty()) return new Answer(ASK_TIME, valid);
                }
                if (problem == null) return new Answer(NarrativeService.restore(reply, names), valid);
            }
            log.warn("세션 {} 대화 답을 버림({}번째): {}", m.getSessionId(), attempt, problem);
        }
        throw new ApiException(HttpStatus.BAD_GATEWAY, "CHAT_FAILED", "답을 만들지 못했습니다. 잠시 뒤 다시 시도해 주세요.");
    }

    /** 약속한 모양이 아니면 null. */
    private static List<Correction> read(JsonNode answer) {
        if (answer == null || !answer.path("reply").isTextual() || !answer.path("corrections").isArray()) return null;
        List<Correction> out = new ArrayList<>();
        for (JsonNode c : answer.path("corrections")) {
            String actual = c.path("actual").asText();
            if (!c.path("startSec").isInt() || !c.path("endSec").isInt()
                || java.util.Arrays.stream(Actual.values()).noneMatch(a -> a.name().equals(actual))) return null;
            out.add(new Correction(c.path("startSec").intValue(), c.path("endSec").intValue(), Actual.valueOf(actual)));
        }
        return out;
    }

    /** 기호 → 이름. 보호자가 말할 만한 다른 아이와 구역도 함께 바꾼다. */
    private Map<String, String> names(Session s, SessionMetrics m, NarrativeService.Facts facts, List<Evidence.Moment> moments) {
        Map<String, String> names = new LinkedHashMap<>();
        names.put(NarrativeService.PET, facts.petName());
        int n = 1;
        for (Pet p : pets.findByHouseholdIdOrderByIdAsc(s.getHouseholdId())) {
            if (!p.getId().equals(m.getPetId()) && !names.containsValue(p.getName())) names.put("{다른아이" + n++ + "}", p.getName());
        }
        List<String> places = new ArrayList<>(facts.zoneStay().keySet());
        moments.forEach(e -> places.add(e.zone()));
        zones.of(s.getZonesJson()).forEach(z -> places.add(z.name()));
        n = 1;
        for (String place : places.stream().filter(p -> p != null && !p.isBlank()).distinct().toList()) names.put("{구역" + n++ + "}", place);
        return names;
    }

    private String input(Session s, SessionMetrics m, NarrativeService.Facts facts, JsonNode result, List<Evidence.Moment> moments,
                         Map<String, String> names, String message, List<Turn> history) {
        List<String> lines = new ArrayList<>();
        lines.add("<분석결과>");
        lines.add(m.getAnxietyIndex() == null ? "이름: " + NarrativeService.PET + "\n행동을 인식하지 못한 기록" : NarrativeService.describe(m, facts, names));
        lines.add("영상 길이: " + m.getDurationSec() + "초");
        lines.add("영상 시작 시각: " + clock(s.getStartedAt()));
        lines.add("시간순 상태:");
        List<Evidence.Span> spans = Evidence.timeline(result);
        List<Evidence.Span> longest = spans.stream().sorted(Comparator.comparingInt((Evidence.Span p) -> p.startSec() - p.endSec())).limit(MAX_SPANS)
            .sorted(Comparator.comparingInt(Evidence.Span::startSec)).toList();
        longest.forEach(p -> lines.add("- " + range(p.startSec(), p.endSec()) + " " + switch (p.kind()) {
            case "REST" -> "편히 쉼"; case "MOVE" -> "움직임"; case "PACING" -> "서성임"; default -> "서 있거나 문 앞에 머묾"; }));
        if (longest.size() < spans.size()) lines.add("- (짧은 상태는 뺐음)");
        lines.add("눈에 띈 장면:");
        moments.forEach(e -> lines.add("- " + range(e.startSec(), e.endSec()) + " " + (e.zone() == null ? "" : symbol(names, e.zone()) + ", ")
            + e.reasons().stream().map(ChatService::reason).collect(Collectors.joining(", "))));
        List<Correction> fixed = corrections.of(s.getId(), m.getPetId());
        if (!fixed.isEmpty()) lines.add("보호자가 이미 고친 구간(위 값에 들어 있음):");
        fixed.forEach(c -> lines.add("- " + range(c.startSec(), c.endSec()) + " " + c.actual()));
        lines.add("</분석결과>");
        if (!history.isEmpty()) {
            lines.add("<지난대화>");
            history.forEach(t -> lines.add((t.role() == Role.USER ? "보호자: " : "답: ") + mask(t.text(), names)));
            lines.add("</지난대화>");
        }
        lines.add("<보호자말>");
        lines.add(mask(message, names));
        lines.add("</보호자말>");
        return String.join("\n", lines);
    }

    /** 이름을 기호로 바꾼다. 꺾쇠와 중괄호는 자료의 경계나 기호로 읽히지 않게 바꾼다. */
    private static String mask(String text, Map<String, String> names) {
        String out = text.strip().replace('<', '(').replace('>', ')').replace('{', '(').replace('}', ')');
        Map<String, String> symbols = new HashMap<>();
        names.forEach((symbol, name) -> symbols.putIfAbsent(name, symbol));
        // 긴 이름부터 찾아야 '거실 창가'가 '거실'로 바뀌지 않는다. 한 번에 바꿔 이미 넣은 기호를 다시 바꾸지 않는다
        String any = symbols.keySet().stream().sorted(Comparator.comparingInt(n -> -n.length())).map(Pattern::quote).collect(Collectors.joining("|"));
        return Pattern.compile(any).matcher(out).replaceAll(r -> Matcher.quoteReplacement(symbols.get(r.group())));
    }

    private static String symbol(Map<String, String> names, String zone) {
        return names.entrySet().stream().filter(e -> e.getKey().startsWith("{구역") && e.getValue().equals(zone)).map(Map.Entry::getKey).findFirst().orElseThrow();
    }

    /** 제안한 구간의 시각은 받은 내용에 없던 숫자여도 문장에 쓸 수 있다. */
    private static String times(Session s, List<Correction> items) {
        return items.stream().map(c -> " " + range(c.startSec(), c.endSec()) + " " + clock(s.getStartedAt().plusSeconds(c.startSec()))
            + " " + clock(s.getStartedAt().plusSeconds(c.endSec()))).collect(Collectors.joining());
    }

    private static String range(int start, int end) {
        return "[" + start + "~" + end + "초] " + NarrativeService.time(start) + "부터 " + NarrativeService.time(end) + "까지";
    }

    /** 12시간제로 말해도 숫자 확인에 걸리지 않게 둘 다 적는다. */
    private static String clock(LocalDateTime t) {
        int hour = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
        return t.getHour() + "시 " + t.getMinute() + "분(" + (t.getHour() < 12 ? "오전 " : "오후 ") + hour + "시 " + t.getMinute() + "분)";
    }

    private static String reason(String reason) {
        return switch (reason) {
            case "ONSET" -> "불안 신호가 처음 보임";
            case "DOOR" -> "문 앞에 가장 오래 머묾";
            case "PACING" -> "가장 오래 서성임";
            case "ABNORMAL" -> "평소와 다른 행동 신호";
            case "CALM" -> "편안해지기 시작";
            case "REST" -> "가장 오래 편안히 있음";
            default -> "가장 오래 움직임";
        };
    }
}
