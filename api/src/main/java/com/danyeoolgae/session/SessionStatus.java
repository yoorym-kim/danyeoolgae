package com.danyeoolgae.session;

import java.util.Set;

/** PLANNED → ACTIVE → ENDED → ANALYZING → ANALYZED, 실패는 FAILED(재처리 가능). 업로드 모드는 PLANNED → ENDED. */
public enum SessionStatus {
    PLANNED, ACTIVE, ENDED, ANALYZING, ANALYZED, FAILED;

    public boolean canMoveTo(SessionStatus next) {
        return switch (this) {
            case PLANNED -> Set.of(ACTIVE, ENDED).contains(next);
            case ACTIVE -> next == ENDED;
            case ENDED -> next == ANALYZING;
            case ANALYZING -> Set.of(ANALYZED, FAILED).contains(next);
            case FAILED -> next == ANALYZING;
            case ANALYZED -> false;
        };
    }
}
