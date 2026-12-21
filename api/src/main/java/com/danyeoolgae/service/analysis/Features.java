package com.danyeoolgae.service.analysis;

import java.util.Map;

/** 세션 하나의 지표. calmAfterSec·anxietyOnsetSec는 해당 상태가 없으면 null. */
public record Features(int durationSec, Integer calmAfterSec, Integer anxietyOnsetSec,
                       double doorZoneRatio, double pacingScore, Map<String, Integer> zoneStaySec) {

    /** 불안지수 계산용 값. 네 가지 모두 클수록 나쁘다(0~1). */
    public double calmDelay() {
        return calmAfterSec == null ? 1.0 : Math.min(1.0, (double) calmAfterSec / durationSec);
    }

    public double onsetEarliness() {
        return anxietyOnsetSec == null ? 0.0 : Math.max(0.0, 1.0 - (double) anxietyOnsetSec / durationSec);
    }
}
