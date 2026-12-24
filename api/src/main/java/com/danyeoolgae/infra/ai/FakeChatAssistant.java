package com.danyeoolgae.infra.ai;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 테스트용. 정해 둔 답을 차례로 돌려주고 받은 내용을 남긴다. */
@Component
@ConditionalOnProperty(name = "app.ai.type", havingValue = "fake")
public class FakeChatAssistant implements ChatAssistant {
    public final Deque<String> replies = new ArrayDeque<>();
    public final List<String> received = new ArrayList<>();
    public boolean enabled = true;

    @Override
    public boolean enabled() { return enabled; }

    @Override
    public String answer(String input) {
        received.add(input);
        return replies.isEmpty() ? "{\"reply\":\"몇 분쯤이었는지 알려 주시겠어요?\",\"corrections\":[]}" : replies.poll();
    }
}
