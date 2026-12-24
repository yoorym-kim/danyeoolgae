package com.danyeoolgae.service;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** E001 기간 요약의 숫자는 단위까지 입력과 같아야 한다. */
class NarrativeCheckTest {
    private static final String INPUT = "기간: 4주\n기록: 모두 5회\n안정으로 본 기록: 5회 가운데 2회\n4주차: 평균 불안지수 20점, 평균 2분 5초";

    @Test
    void E001_countsMustMatchTheirUnit() {
        assertNull(NarrativeService.miscounted("4주 동안 5회 기록됐고 4주차는 20점, 신호는 2분 5초에 보였습니다.", INPUT));
        assertNotNull(NarrativeService.miscounted("5회 가운데 4회가 안정이었습니다.", INPUT));
        assertNotNull(NarrativeService.miscounted("5주차에 낮아졌습니다.", INPUT));
    }
}
