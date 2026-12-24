package com.danyeoolgae.service;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** R009 E001 Claude가 쓴 문장을 내보내기 전에 거르는 검사. 결과표는 docs/tech-report.md 9번 */
class NarrativeCheckTest {
    private static final String INPUT = "기간: 4주\n기록: 모두 5회\n안정으로 본 기록: 5회 가운데 2회\n4주차: 평균 불안지수 20점, 평균 2분 5초";

    @Test
    void E001_countsMustMatchTheirUnit() {
        assertNull(NarrativeService.miscounted("4주 동안 5회 기록됐고 4주차는 20점, 신호는 2분 5초에 보였습니다.", INPUT));
        assertNotNull(NarrativeService.miscounted("5회 가운데 4회가 안정이었습니다.", INPUT));
        assertNotNull(NarrativeService.miscounted("5주차에 낮아졌습니다.", INPUT));
    }

    /** 보내는 값과 그 값을 바르게 옮긴 문장, 뜻을 바꿔 잘못 옮긴 문장. 모두 실제 답이 아니라 개발하며 지어낸 문장이다. */
    private record Case(String grade, Integer delta, String input, List<String> right, Map<String, List<String>> wrong) {}

    private static final List<Case> CASES = List.of(
        new Case("STABLE", -8, "등급: 안정\n불안지수: 22점\n영상 길이: 42분 10초\n안정까지 걸린 시간: 2분 5초\n불안 신호가 처음 보인 시점: 신호 없음\n이전 외출의 불안지수: 30점\n이전 외출과의 차이: 8점 낮아짐\n다음 외출 제안: 안정 상태가 3회 이어졌어요.",
            List.of("{아이}는 2분 5초 만에 편안해졌고, 불안지수는 이전 외출보다 8점 낮아졌어요.", "불안지수가 30점에서 22점으로 내려갔어요.",
                "지난번에는 지수가 높았는데 이번에는 편안하게 보냈어요.", "안정 등급이에요. 이전보다 점수가 낮아졌고 안정이 3회 이어졌어요."),
            wrong(List.of("{아이}는 2분 6초 만에 편안해졌어요.", "불안지수가 이전보다 9점 낮아졌어요."),
                List.of("{아이}는 2시간 5초 만에 편안해졌어요.", "안정이 3분 이어졌어요.", "지수가 이전보다 8분 낮아졌어요."),
                List.of("불안지수가 이전 외출보다 8점 높아졌어요.", "불안지수가 30점에서 22점으로 올라갔어요.", "이전보다 점수가 높아졌어요.", "지난 외출보다 더 불안해했어요."),
                List.of("이번 외출은 경미 등급이에요.", "등급은 불안이에요.", "전체적으로 많이 불안해한 외출이었어요."))),
        new Case("ANXIOUS", 14, "등급: 불안\n불안지수: 66점 (잠정)\n영상 길이: 1시간 3분\n안정까지 걸린 시간: 안정된 구간 없음\n불안 신호가 처음 보인 시점: 영상 시작 후 4분\n{구역1}에 머문 시간: 21분\n이전 외출의 불안지수: 52점\n이전 외출과의 차이: 14점 높아짐\n다음 외출 제안: 직전 단계로 돌아가 보세요.",
            List.of("{아이}는 4분쯤부터 불안 신호를 보였고 {구역1}에 21분 머물렀어요.", "이전 외출보다 불안지수가 14점 올랐어요. 아직 기록이 적어 달라질 수 있어요.",
                "점수가 지난번에 비해 높은 편이에요.", "이전보다 신호가 빨라졌고 점수도 14점 높아졌어요."),
            wrong(List.of("{아이}는 5분쯤부터 불안 신호를 보였어요.", "{구역1}에 25분 머물렀어요."),
                List.of("{구역1}에 21초 머물렀어요.", "{아이}는 4시간쯤부터 신호를 보였어요.", "지수가 14분 높아졌어요."),
                List.of("이전 외출보다 불안지수가 14점 줄었어요.", "불안지수가 52점에서 66점으로 떨어졌어요.", "지난번에 비해 점수가 낮은 편이에요.", "지난 외출보다 한결 나아졌어요."),
                List.of("안정 등급으로 나왔어요.", "등급이 '경미'예요.", "이번에는 편안하게 잘 지냈어요."))),
        new Case("MILD", 0, "등급: 경미\n불안지수: 41점\n영상 길이: 30분\n안정까지 걸린 시간: 11분\n불안 신호가 처음 보인 시점: 영상 시작부터\n이전 외출의 불안지수: 41점\n이전 외출과의 차이: 같음\n다음 외출 제안: 같은 길이로 한 번 더 해 보세요.",
            List.of("{아이}는 11분 만에 편안해졌고 불안지수는 이전 외출과 같았어요.", "경미 등급이지만 30분 가운데 뒤쪽은 편안했어요."),
            wrong(List.of("{아이}는 12분 만에 편안해졌어요."), List.of("{아이}는 11초 만에 편안해졌어요."),
                List.of("이전 외출보다 지수가 낮아졌어요.", "지난번보다 점수가 조금 올랐어요."), List.of("불안 등급이에요."))));

    private static Map<String, List<String>> wrong(List<String> number, List<String> unit, List<String> direction, List<String> grade) {
        Map<String, List<String>> w = new LinkedHashMap<>();
        w.put("없는 숫자", number);
        w.put("바뀐 단위", unit);
        w.put("거꾸로 쓴 변화", direction);
        w.put("다른 등급", grade);
        w.put("진단·치료 표현", List.of("분리불안 증상으로 보여요.", "병원에서 진단을 받아 보세요.", "약을 먹이면 좋아요.", "치료가 필요해요."));
        w.put("모르는 이름", List.of("{아빠}가 돌아왔어요.", "{구역9}에 머물렀어요."));
        return w;
    }

    private static boolean caughtBefore(Case c, String text) {
        return NarrativeService.problem(text, c.input, Set.of("{아이}", "{구역1}")) != null;
    }

    private static boolean caught(Case c, String text) {
        return caughtBefore(c, text) || NarrativeService.miscounted(text, c.input) != null || NarrativeService.reversed(text, c.input) != null
            || NarrativeService.misjudged(text, c.grade, c.delta) != null;
    }

    @Test
    void R009_wrongSentencesAreCaughtAndRightOnesPass() {
        Map<String, int[]> count = new LinkedHashMap<>();
        List<String> missed = new ArrayList<>();
        for (Case c : CASES) {
            for (String text : c.right) assertFalse(caught(c, text), text);
            c.wrong.forEach((kind, texts) -> {
                int[] n = count.computeIfAbsent(kind, k -> new int[3]);
                for (String text : texts) {
                    n[0]++;
                    if (caughtBefore(c, text)) n[1]++;
                    if (caught(c, text)) n[2]++; else missed.add(kind + ": " + text);
                }
            });
        }
        count.forEach((kind, n) -> System.out.println("| " + kind + " | " + n[0] + " | " + n[1] + " | " + n[2] + " |"));
        System.out.println("놓침 " + missed);
        // 숫자나 등급 이름 없이 느낌만 바꾼 문장은 규칙으로 잡지 못한다. 놓친 것이 이것뿐인지 본다
        assertEquals(Set.of("거꾸로 쓴 변화: 지난 외출보다 더 불안해했어요.", "거꾸로 쓴 변화: 지난 외출보다 한결 나아졌어요.",
            "다른 등급: 전체적으로 많이 불안해한 외출이었어요.", "다른 등급: 이번에는 편안하게 잘 지냈어요."), Set.copyOf(missed));
    }
}
