package com.danyeoolgae.infra.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.models.messages.JsonOutputFormat;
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

/** Claude API 호출. 키나 모델이 비어 있으면 꺼진 상태로 두고, 이 기능이 없어도 리포트는 그대로 보여 준다. */
@Component
@ConditionalOnProperty(name = "app.ai.type", havingValue = "claude", matchIfMissing = true)
public class ClaudeClient {
    /** 생각하는 토큰도 함께 센다. 답은 짧다. */
    private static final long MAX_TOKENS = 4000;

    private final AnthropicClient client;
    private final String model;

    public ClaudeClient(@Value("${app.ai.api-key:}") String apiKey, @Value("${app.ai.model:}") String model,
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

    boolean enabled() { return client != null; }

    /** @param format 정해진 모양의 JSON으로 답하게 할 때만. 아니면 null */
    String ask(String instructions, String message, JsonOutputFormat format) {
        if (client == null) throw new AiException("Claude API가 설정되지 않았습니다.", null);
        OutputConfig.Builder output = OutputConfig.builder().effort(OutputConfig.Effort.LOW); // 정해진 값을 옮기는 일이라 낮게 둔다
        if (format != null) output.format(format);
        MessageCreateParams params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(MAX_TOKENS)
            .outputConfig(output.build())
            .system(instructions)
            .addUserMessage(message)
            .build();
        Message answer;
        try {
            answer = client.messages().create(params);
        } catch (RateLimitException e) {
            throw new AiException("Claude API 사용 한도를 넘었습니다.", e);
        } catch (AnthropicServiceException e) {
            throw new AiException("Claude API가 " + e.statusCode() + "로 답했습니다.", e);
        } catch (AnthropicException e) {
            throw new AiException("Claude API에 연결하지 못했습니다.", e);
        }
        if (!answer.stopReason().equals(Optional.of(StopReason.END_TURN))) { // 거절했거나 중간에 잘린 답은 쓰지 않는다
            throw new AiException("답을 끝까지 받지 못했습니다: " + answer.stopReason().map(Object::toString).orElse("이유 없음"), null);
        }
        return answer.content().stream().flatMap(b -> b.text().stream()).map(t -> t.text()).collect(Collectors.joining()).strip();
    }
}
