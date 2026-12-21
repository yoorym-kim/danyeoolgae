package com.danyeoolgae.infra.queue;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/** SQS 분석 큐. 자격 증명은 기본 체인(환경 변수·IAM 역할)을 쓴다. */
@Component
@ConditionalOnProperty(name = "app.queue.type", havingValue = "sqs")
public class SqsAnalysisQueue implements AnalysisQueue {
    private final SqsClient sqs;
    private final String queueUrl;

    public SqsAnalysisQueue(@Value("${app.queue.url}") String queueUrl, @Value("${app.queue.region}") String region) {
        this.queueUrl = queueUrl;
        this.sqs = SqsClient.builder().region(Region.of(region)).build();
    }

    @Override
    public void send(String messageBody) {
        sqs.sendMessage(SendMessageRequest.builder().queueUrl(queueUrl).messageBody(messageBody).build());
    }
}
