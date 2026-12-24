package com.danyeoolgae.infra.ai;

/** 보호자의 말에서 고칠 구간을 찾아 제안한다. 점수와 등급은 정하지 않는다. */
public interface ChatAssistant {
    /** 키와 모델이 설정돼 쓸 수 있는지. */
    boolean enabled();

    /**
     * {"reply": 문장, "corrections": [{"startSec", "endSec", "actual"}]} 모양의 JSON을 돌려준다.
     * 값이 맞는지는 부르는 쪽이 확인한다. 답을 받지 못하면 {@link AiException}.
     */
    String answer(String input);
}
