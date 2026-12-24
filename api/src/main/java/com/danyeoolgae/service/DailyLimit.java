package com.danyeoolgae.service;

import com.danyeoolgae.config.TimeConfig;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

/** 비용이나 저장량이 예상 밖으로 늘지 않게 하는 하루 한도. 가구나 사용자마다 센다. 서버가 한 대라 메모리에서 센다. 한국 시각 자정에 다시 센다. */
class DailyLimit {
    private final int perKey, total;
    private final Clock clock;
    private final Map<Long, Integer> used = new HashMap<>();
    private int usedTotal;
    private LocalDate day;

    DailyLimit(int perKey, int total, Clock clock) {
        this.perKey = perKey;
        this.total = total;
        this.clock = clock;
    }

    /** 한 번 쓴다. 남은 것이 없으면 false. */
    synchronized boolean take(Long key) {
        LocalDate today = LocalDate.now(clock.withZone(TimeConfig.KOREA));
        if (!today.equals(day)) {
            day = today;
            used.clear();
            usedTotal = 0;
        }
        if (usedTotal >= total || used.getOrDefault(key, 0) >= perKey) return false;
        usedTotal++;
        used.merge(key, 1, Integer::sum);
        return true;
    }
}
