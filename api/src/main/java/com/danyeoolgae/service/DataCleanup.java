package com.danyeoolgae.service;

import com.danyeoolgae.config.TimeConfig;
import com.danyeoolgae.infra.storage.VideoStorage;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 저장소의 영상·캡처·사진과 탈퇴한 계정을 지운다(S008, M003).
 * 파일을 지운 뒤에 지웠다고 기록하므로, 중간에 실패하면 다음 주기에 다시 지운다.
 */
@Service
public class DataCleanup {
    /** 탈퇴한 뒤 계정 정보까지 지우는 데 걸리는 기간. */
    public static final int ACCOUNT_DAYS = 30;
    /** 올리지 않은 세션을 남겨 두는 기간. 버킷 수명주기 규칙(aws.yml)이 올리다 만 파트를 3일 뒤에 지우므로, 그보다 길게 둔다. */
    static final int UNSTARTED_DAYS = 4;
    /** 구역 제안을 남겨 두는 시간. 화면에서 답을 기다리는 동안만 있으면 된다. */
    static final int SUGGESTION_HOURS = 1;
    private static final Logger log = LoggerFactory.getLogger(DataCleanup.class);

    /** 가구에 속한 행. 외래 키가 가리키는 쪽을 나중에 지운다. */
    private static final List<String> HOUSEHOLD_ROWS = List.of(
        "delete from notifications where household_id = ?",
        "delete from share_links where report_id in (select id from share_reports where household_id = ?)",
        "delete from share_links where session_id in (select id from sessions where household_id = ?)",
        "delete from share_reports where household_id = ?",
        "delete from track_assignments where session_id in (select id from sessions where household_id = ?)",
        "delete from session_corrections where session_id in (select id from sessions where household_id = ?)",
        "delete from session_metrics where session_id in (select id from sessions where household_id = ?)",
        "delete from analysis_results where session_id in (select id from sessions where household_id = ?)",
        "delete from session_pets where session_id in (select id from sessions where household_id = ?)",
        "delete from sessions where household_id = ?",
        "delete from zones where scene_id in (select id from scenes where household_id = ?)",
        "delete from scenes where household_id = ?",
        "delete from pets where household_id = ?",
        "delete from household_invites where household_id = ?",
        "delete from household_members where household_id = ?",
        "delete from households where id = ?");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final VideoStorage storage;
    private final Clock clock;
    private final int videoDays;

    public DataCleanup(JdbcTemplate jdbc, TransactionTemplate tx, VideoStorage storage, Clock clock,
                       @Value("${app.retention.video-days}") int videoDays) {
        if (videoDays < 1) throw new IllegalArgumentException("영상 보관 기간은 1일 이상이어야 합니다.");
        this.jdbc = jdbc;
        this.tx = tx;
        this.storage = storage;
        this.clock = clock;
        this.videoDays = videoDays;
    }

    /** 영상이 지워지는 시각. createdAt은 한국 시각. */
    public LocalDateTime videoExpiresAt(LocalDateTime createdAt) { return createdAt.plusDays(videoDays); }

    @Scheduled(initialDelayString = "${app.retention.initial-delay-ms:60000}", fixedDelayString = "${app.retention.interval-ms:3600000}")
    public void run() {
        LocalDateTime now = LocalDateTime.now(clock.withZone(TimeConfig.KOREA));
        // PLANNED는 완성된 파일이 없다. 올리다 만 파트는 버킷 수명주기 규칙이 지운다
        jdbc.queryForList("select id from sessions where files_deleted_at is null and object_key is not null and status <> 'PLANNED' and created_at <= ?",
            Long.class, Timestamp.valueOf(now.minusDays(videoDays))).forEach(id -> deleteSessionFiles(id, now));
        deleteUnstarted(now);
        deleteSuggestions("created_at <= ?", Timestamp.valueOf(now.minusHours(SUGGESTION_HOURS)));
        jdbc.queryForList("select id from households where deleted_at is not null", Long.class).forEach(this::deleteHouseholdFiles);
        jdbc.queryForList("select id from households where deleted_at <= ?", Long.class, Timestamp.valueOf(now.minusDays(ACCOUNT_DAYS)))
            .forEach(this::purge);
        // 가족이 남아 있어 가구는 두고 계정만 탈퇴한 사람. 알림과 토큰은 탈퇴할 때 지웠다
        attempt("탈퇴한 계정", () -> jdbc.update("delete from users where deleted_at <= ? and id not in (select user_id from household_members)",
            Timestamp.valueOf(now.minusDays(ACCOUNT_DAYS))));
        // 만료됐다고 알릴 수 있게 하루 더 둔다
        attempt("만료된 초대", () -> jdbc.update("delete from household_invites where expires_at < ?", Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC).minusDays(1))));
        // 바꾼 토큰은 다시 쓰이는지 보려고 만료될 때까지 남겨 둔다
        attempt("만료된 토큰", () -> jdbc.update("delete from refresh_tokens where expires_at < ?", Timestamp.valueOf(LocalDateTime.now())));
    }

    /** 취소했거나 끝까지 올리지 않은 세션. 분석한 적이 없어 딸린 행은 아이 목록뿐이다. */
    private void deleteUnstarted(LocalDateTime now) {
        attempt("올리지 않은 세션", () -> tx.executeWithoutResult(t -> {
            // 지우는 사이에 업로드가 끝나지 않도록 행을 잠근다. 탈퇴한 가구의 것은 purge가 지운다
            for (Long id : jdbc.queryForList("select id from sessions where status = 'PLANNED' and created_at <= ?"
                    + " and household_id in (select id from households where deleted_at is null) for update",
                Long.class, Timestamp.valueOf(now.minusDays(UNSTARTED_DAYS)))) {
                jdbc.update("delete from session_pets where session_id = ?", id);
                jdbc.update("delete from sessions where id = ?", id);
            }
        }));
    }

    /** 구역 제안과 거기에만 쓴 화면. 장면에 저장한 화면은 두고 행만 지운다. */
    private void deleteSuggestions(String where, Object arg) {
        jdbc.query("select id, scene_id, image_key from zone_suggestions where " + where,
            (rs, i) -> new Object[] {rs.getLong("id"), rs.getLong("scene_id"), rs.getString("image_key")}, arg)
            .forEach(s -> attempt("구역 제안 " + s[0], () -> {
                if (ZoneSuggestionService.isOwn((Long) s[1], (String) s[2])) storage.delete((String) s[2]);
                jdbc.update("delete from zone_suggestions where id = ?", s[0]);
            }));
    }

    /** 탈퇴한 가구의 파일을 모두 지운다. 실패한 것은 다음 주기에 다시 시도한다. */
    public void deleteHouseholdFiles(Long householdId) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(TimeConfig.KOREA));
        jdbc.query("select id, object_key, upload_id from sessions where household_id = ? and status = 'PLANNED' and upload_id is not null and files_deleted_at is null",
            (rs, i) -> new String[] {rs.getString("object_key"), rs.getString("upload_id")}, householdId)
            .forEach(u -> attempt("업로드 " + u[0], () -> storage.abort(u[0], u[1])));
        // 탈퇴할 때 분석 중이던 영상은 워커가 캡처를 뒤늦게 올릴 수 있어, 한 시간이 지난 뒤에 지웠다고 기록한다
        jdbc.query("select s.id, s.status = 'ANALYZING' and h.deleted_at > ? as late from sessions s join households h on h.id = s.household_id"
                + " where s.household_id = ? and s.files_deleted_at is null",
            (rs, i) -> new Object[] {rs.getLong("id"), rs.getBoolean("late")}, Timestamp.valueOf(now.minusHours(1)), householdId)
            .forEach(s -> deleteSessionFiles((Long) s[0], (Boolean) s[1] ? null : now));
        deleteSuggestions("scene_id in (select id from scenes where household_id = ?)", householdId);
        jdbc.queryForList("select id from pets where household_id = ? and photo_key is not null", Long.class, householdId)
            .forEach(id -> attempt("사진 " + id, () -> {
                storage.deletePrefix("pets/" + id + "/");
                jdbc.update("update pets set photo_key = null where id = ?", id);
            }));
        jdbc.queryForList("select id from scenes where household_id = ? and image_key is not null", Long.class, householdId)
            .forEach(id -> attempt("장면 사진 " + id, () -> {
                storage.deletePrefix("scenes/" + id + "/");
                jdbc.update("update scenes set image_key = null where id = ?", id);
            }));
    }

    /** @param markAt null이면 지웠다고 기록하지 않아 다음 주기에 다시 지운다. */
    private void deleteSessionFiles(Long id, LocalDateTime markAt) {
        attempt("세션 " + id, () -> {
            storage.deletePrefix("sessions/" + id + "/");
            if (markAt != null) jdbc.update("update sessions set files_deleted_at = ? where id = ?", Timestamp.valueOf(markAt), id);
        });
    }

    private void purge(Long householdId) {
        // 지우지 못한 파일이 있으면 어느 세션 것인지 잃지 않도록 행을 남겨 둔다
        Integer left = jdbc.queryForObject("select (select count(*) from sessions where household_id = ? and files_deleted_at is null)"
            + " + (select count(*) from pets where household_id = ? and photo_key is not null)"
            + " + (select count(*) from scenes where household_id = ? and image_key is not null)"
            + " + (select count(*) from zone_suggestions where scene_id in (select id from scenes where household_id = ?))",
            Integer.class, householdId, householdId, householdId, householdId);
        if (left != null && left > 0) return;
        attempt("가구 " + householdId, () -> tx.executeWithoutResult(t -> {
            List<Long> users = jdbc.queryForList("select user_id from household_members where household_id = ?", Long.class, householdId);
            for (String sql : HOUSEHOLD_ROWS) jdbc.update(sql, householdId);
            for (Long user : users) {
                jdbc.update("delete from refresh_tokens where user_id = ?", user);
                jdbc.update("delete from users where id = ?", user);
            }
        }));
    }

    /** 하나가 실패해도 나머지는 지운다. */
    private void attempt(String what, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.warn("{} 삭제 실패, 다음 주기에 다시 시도합니다.", what, e);
        }
    }
}
