package com.danyeoolgae.infra.queue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.queue.type", havingValue = "fake")
public class FakeAnalysisQueue implements AnalysisQueue {
    private final List<String> messages = new CopyOnWriteArrayList<>();

    @Override
    public void send(String messageBody) { messages.add(messageBody); }

    public List<String> messages() { return messages; }
}
