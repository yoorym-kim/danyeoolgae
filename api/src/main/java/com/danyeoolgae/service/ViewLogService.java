package com.danyeoolgae.service;

import com.danyeoolgae.config.TimeConfig;
import io.swagger.v3.oas.annotations.media.Schema;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.TreeMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** N006 영상을 얼마나 자주 다시 보는지. 여러 장면을 이어서 눌러도 한 번 본 것이라, 같은 사람이 잠시 뒤 다시 재생한 것은 세지 않는다. */
@Service
public class ViewLogService {
    static final int SAME_VIEW_MINUTES = 30;

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ViewLogService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** date는 본 날(한국 시각). 주 단위면 그 주의 월요일. */
    public record ViewPoint(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate date,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int count) {}

    public void record(Long userId, Long sessionId) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(TimeConfig.KOREA));
        Integer recent = jdbc.queryForObject("select count(*) from view_logs where session_id = ? and user_id = ? and viewed_at > ?",
            Integer.class, sessionId, userId, Timestamp.valueOf(now.minusMinutes(SAME_VIEW_MINUTES)));
        if (recent != null && recent > 0) return;
        jdbc.update("insert into view_logs(session_id, user_id, viewed_at) values (?, ?, ?)", sessionId, userId, Timestamp.valueOf(now));
    }

    /** 그 아이가 나온 외출의 영상을 가족이 본 횟수. 보지 않은 구간은 뺀다. */
    public List<ViewPoint> points(Long petId, LocalDate from, LocalDate to, boolean week) {
        TreeMap<LocalDate, Integer> counts = new TreeMap<>();
        jdbc.query("select v.viewed_at from view_logs v join session_pets p on p.session_id = v.session_id"
                + " where p.pet_id = ? and v.viewed_at >= ? and v.viewed_at < ?",
            rs -> {
                LocalDate day = rs.getTimestamp(1).toLocalDateTime().toLocalDate();
                counts.merge(week ? day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) : day, 1, Integer::sum);
            }, petId, Timestamp.valueOf(from.atStartOfDay()), Timestamp.valueOf(to.plusDays(1).atStartOfDay()));
        return counts.entrySet().stream().map(e -> new ViewPoint(e.getKey(), e.getValue())).toList();
    }
}
