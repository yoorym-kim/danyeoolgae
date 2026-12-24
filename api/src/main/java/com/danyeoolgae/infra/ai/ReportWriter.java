package com.danyeoolgae.infra.ai;

/** 계산이 끝난 지표를 문장으로 옮긴다. 불안지수와 등급은 여기서 정하지 않는다. */
public interface ReportWriter {
    /** 키와 모델이 설정돼 쓸 수 있는지. */
    boolean enabled();

    /** 지표 목록을 받아 설명 문장을 돌려준다. 만들지 못하면 {@link AiException}. */
    String write(String facts);

    /** 기간 리포트의 값을 받아 전문가가 읽을 요약을 돌려준다. 만들지 못하면 {@link AiException}. */
    String writePeriod(String facts);
}
