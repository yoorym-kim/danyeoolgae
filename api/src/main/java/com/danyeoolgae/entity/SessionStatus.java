package com.danyeoolgae.entity;

import java.util.Set;

/** PLANNED → ACTIVE → ENDED → ANALYZING → ANALYZED, 실패는 FAILED. ANALYZED와 FAILED는 다시 분석하면 ENDED로 돌아간다. 업로드 모드는 PLANNED → ENDED. */
public enum SessionStatus {
    PLANNED, ACTIVE, ENDED, ANALYZING, ANALYZED, FAILED;

    public boolean canMoveTo(SessionStatus next) {
        return switch (this) {
            case PLANNED -> Set.of(ACTIVE, ENDED).contains(next);
            case ACTIVE -> next == ENDED;
            case ENDED -> next == ANALYZING;
            case ANALYZING -> Set.of(ANALYZED, FAILED).contains(next);
            case FAILED -> Set.of(ANALYZING, ENDED).contains(next);
            case ANALYZED -> next == ENDED;
        };
    }
}
