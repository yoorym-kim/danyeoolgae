package com.danyeoolgae.infra.queue;

/** 분석 요청 큐. 운영은 SQS, 로컬·테스트는 메모리 구현. */
public interface AnalysisQueue {
    void send(String messageBody);
}
