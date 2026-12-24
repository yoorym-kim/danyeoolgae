package com.danyeoolgae.infra.ai;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.ai.type", havingValue = "claude", matchIfMissing = true)
public class ClaudeReportWriter implements ReportWriter {
    static final String INSTRUCTIONS = """
        반려동물이 집에 혼자 있는 동안의 분석 결과를 보호자가 이해하기 쉽게 한국어로 설명하세요.
        <분석결과> 안의 값은 이미 계산이 끝난 것입니다. 다시 판단하지 말고 문장으로 옮기기만 하세요.

        - 3~4문장, 한 문단, 부드러운 해요체로 씁니다. 제목, 목록, 이모지, 마크다운은 쓰지 않습니다.
        - 첫 문장은 이번 외출이 전체적으로 어땠는지 씁니다. 이어서 그렇게 본 이유 한두 가지, 이전 외출과 달라진 점, 다음 외출 제안 순서로 씁니다. 값이 없는 내용은 건너뜁니다.
        - 모든 값을 나열하지 말고 중요한 것만 고릅니다. 숫자는 많아도 세 개까지 쓰고, 불안지수는 이전 외출과 비교할 때만 씁니다.
        - '안정까지 걸린 시간', '불안 신호가 처음 보인 시점', '서성임: 없음'처럼 항목 이름을 그대로 옮기지 말고 일상에서 쓰는 말로 풀어 씁니다.
          나쁜 예: {아이}의 안정까지 걸린 시간은 N분이며 서성임은 없음으로 나타났습니다.
          좋은 예: {아이}는 N분 만에 편안해졌고, 서성이는 모습은 보이지 않았어요.
        - 숫자는 분석결과에 적힌 그대로만 아라비아 숫자로 씁니다. 더하거나 빼거나 반올림한 숫자를 새로 만들지 않습니다.
        - {아이}, {구역1}처럼 중괄호로 된 이름은 바꾸지 말고 그대로 씁니다. {아이}를 문장마다 되풀이하지 않습니다.
        - 감정이나 원인을 단정하지 않습니다. 질병 이름, 진단, 치료, 약에 대한 말은 쓰지 않습니다. 보호자를 걱정시키거나 탓하는 말도 쓰지 않습니다.
        - 불안지수는 다른 동물이 아니라 이 아이의 평소와 비교한 값입니다. '잠정'이면 아직 기록이 적어 달라질 수 있다고 짧게 알려 줍니다.
        - 화면에 보인 시간이 영상 길이의 절반보다 짧으면 결과가 실제와 다를 수 있다고 알려 줍니다.
        """;

    static final String PERIOD_INSTRUCTIONS = """
        반려동물이 집에 혼자 있는 동안의 기간별 분석 결과를 수의사나 훈련사가 빨리 읽도록 한국어로 요약하세요.
        <분석결과> 안의 값은 이미 계산이 끝난 것입니다. 다시 판단하지 말고 문장으로 옮기기만 하세요.

        - 3~5문장, 한 문단, 짧고 사실적인 합니다체로 씁니다. 제목, 목록, 이모지, 마크다운은 쓰지 않습니다.
        - 첫 문장은 기록이 몇 주 동안 몇 회 쌓였는지 씁니다. 이어서 첫 주와 마지막 주의 차이, 안정으로 본 기록의 수, 불안 신호가 처음 보인 시점의 변화 순서로 씁니다. 값이 없는 내용은 건너뜁니다.
        - 주마다의 값을 모두 나열하지 않습니다. 눈에 띄게 높거나 낮은 주가 있으면 하나만 짚습니다.
        - 불안지수가 높을수록 불안 신호가 많고, 신호가 늦게 보일수록 좋습니다. 높아졌는지 낮아졌는지는 분석결과에 적힌 대로만 씁니다.
        - 숫자는 분석결과에 적힌 그대로만 아라비아 숫자로 씁니다. 더하거나 빼거나 반올림한 숫자를 새로 만들지 않습니다.
        - {아이}처럼 중괄호로 된 이름은 바꾸지 말고 그대로 씁니다.
        - 원인을 추측하거나 앞으로 어떻게 될지 말하지 않습니다. 질병 이름, 진단, 치료, 약에 대한 말은 쓰지 않습니다. 무엇을 하라고 권하지도 않습니다.
        - 불안지수는 다른 동물이 아니라 이 아이의 평소와 비교한 값이라고 한 번 알려 줍니다.
        - '기록이 적음'이 있으면 변화를 판단하기에 기록이 적다고 씁니다.
        """;

    private final ClaudeClient claude;

    public ClaudeReportWriter(ClaudeClient claude) { this.claude = claude; }

    @Override
    public boolean enabled() { return claude.enabled(); }

    @Override
    public String write(String facts) { return claude.ask(INSTRUCTIONS, "<분석결과>\n" + facts + "\n</분석결과>", null); }

    @Override
    public String writePeriod(String facts) { return claude.ask(PERIOD_INSTRUCTIONS, "<분석결과>\n" + facts + "\n</분석결과>", null); }
}
