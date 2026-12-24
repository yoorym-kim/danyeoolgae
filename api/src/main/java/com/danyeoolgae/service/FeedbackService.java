package com.danyeoolgae.service;

import com.danyeoolgae.config.TimeConfig;
import com.danyeoolgae.global.exception.ApiException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 사용자가 개발자에게 남긴 말. 화면에서는 다시 보여 주지 않고 DB에서 읽는다. 계정을 지우면 함께 지워진다(외래 키). */
@Service
public class FeedbackService {
    public static final int MAX_LENGTH = 2000;
    /** 한 사람이 하루에 보내는 수와 하루 전체(제안값). DB를 채우는 장난을 막는다. */
    static final int DAILY_PER_USER = 10, DAILY_TOTAL = 500;

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final DailyLimit limit;

    public FeedbackService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.limit = new DailyLimit(DAILY_PER_USER, DAILY_TOTAL, clock);
    }

    public void save(Long userId, String content) {
        if (!limit.take(userId)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "오늘은 더 보낼 수 없습니다. 내일 다시 보내 주세요.");
        }
        jdbc.update("insert into feedbacks(user_id, content, created_at) values (?, ?, ?)", userId, content,
            Timestamp.valueOf(LocalDateTime.now(clock.withZone(TimeConfig.KOREA))));
    }
}
