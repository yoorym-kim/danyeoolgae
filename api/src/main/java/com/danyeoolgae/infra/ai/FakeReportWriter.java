package com.danyeoolgae.infra.ai;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 테스트용. 정해 둔 문장을 차례로 돌려주고 받은 내용을 남긴다. */
@Component
@ConditionalOnProperty(name = "app.ai.type", havingValue = "fake")
public class FakeReportWriter implements ReportWriter {
    public final Deque<String> replies = new ArrayDeque<>();
    public final List<String> received = new ArrayList<>();

    @Override
    public boolean enabled() { return true; }

    @Override
    public String write(String facts) { return reply(facts, "{아이}는 이번 외출을 편안하게 보냈어요."); }

    @Override
    public String writePeriod(String facts) { return reply(facts, "{아이}의 불안지수는 기간 동안 비슷했습니다."); }

    private String reply(String facts, String usual) {
        received.add(facts);
        return replies.isEmpty() ? usual : replies.poll();
    }
}
