package com.danyeoolgae.infra.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import java.time.Duration;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Claude API로 문장을 만든다. 키나 모델이 비어 있으면 꺼진 상태로 두고 리포트는 그대로 보여 준다. */
@Component
@ConditionalOnProperty(name = "app.ai.type", havingValue = "claude", matchIfMissing = true)
public class ClaudeReportWriter implements ReportWriter {
    /** 생각하는 토큰도 함께 센다. 답은 네 문장 이하다. */
    private static final long MAX_TOKENS = 4000;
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

    private final AnthropicClient client;
    private final String model;

    public ClaudeReportWriter(@Value("${app.ai.api-key:}") String apiKey, @Value("${app.ai.model:}") String model,
                              @Value("${app.ai.base-url:}") String baseUrl) {
        this.model = model;
        if (apiKey.isBlank() || model.isBlank()) {
            this.client = null;
            return;
        }
        var builder = AnthropicOkHttpClient.builder().apiKey(apiKey).timeout(Duration.ofSeconds(30)).maxRetries(1);
        if (!baseUrl.isBlank()) builder.baseUrl(baseUrl);
        this.client = builder.build();
    }

    @Override
    public boolean enabled() { return client != null; }

    @Override
    public String write(String facts) {
        if (client == null) throw new ReportWriterException("Claude API가 설정되지 않았습니다.", null);
        MessageCreateParams params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(MAX_TOKENS)
            .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build()) // 정해진 값을 옮기는 일이라 낮게 둔다
            .system(INSTRUCTIONS)
            .addUserMessage("<분석결과>\n" + facts + "\n</분석결과>")
            .build();
        Message answer;
        try {
            answer = client.messages().create(params);
        } catch (RateLimitException e) {
            throw new ReportWriterException("Claude API 사용 한도를 넘었습니다.", e);
        } catch (AnthropicServiceException e) {
            throw new ReportWriterException("Claude API가 " + e.statusCode() + "로 답했습니다.", e);
        } catch (AnthropicException e) {
            throw new ReportWriterException("Claude API에 연결하지 못했습니다.", e);
        }
        if (!answer.stopReason().equals(Optional.of(StopReason.END_TURN))) { // 거절했거나 중간에 잘린 답은 쓰지 않는다
            throw new ReportWriterException("답을 끝까지 받지 못했습니다: " + answer.stopReason().map(Object::toString).orElse("이유 없음"), null);
        }
        return answer.content().stream().flatMap(b -> b.text().stream()).map(t -> t.text()).collect(Collectors.joining()).strip();
    }
}
