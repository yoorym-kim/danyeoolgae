package com.danyeoolgae;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** N006 영상 열람 기록. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ViewLogTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;

    private ResultActions call(String t, String url, String json) throws Exception {
        return mvc.perform(post("/api/v1" + url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private JsonNode body(ResultActions a) throws Exception { return om.readTree(a.andReturn().getResponse().getContentAsString()); }

    private String login(String email) throws Exception {
        String who = "{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"}";
        call("", "/auth/signup", who).andExpect(status().isCreated());
        return body(call("", "/auth/login", who)).at("/data/accessToken").asText();
    }

    private long pet(String t, String name) throws Exception {
        return body(call(t, "/pets", "{\"name\":\"" + name + "\",\"species\":\"DOG\"}")).at("/data/petId").asLong();
    }

    private ResultActions views(String t, long pet, String unit) throws Exception {
        return mvc.perform(get("/api/v1/pets/" + pet + "/views?from=2026-01-05&to=2030-12-31&unit=" + unit).header("Authorization", "Bearer " + t));
    }

    private int rows(long session) {
        return jdbc.queryForObject("select count(*) from view_logs where session_id = ?", Integer.class, session);
    }

    @Test
    void countsViewsPerPetAndPeriod() throws Exception {
        String t = login("viewlog@example.com");
        long scene = body(call(t, "/scenes", "{\"name\":\"거실\"}")).at("/data/sceneId").asLong();
        long pet = pet(t, "보리"), other = pet(t, "콩이");
        long session = body(call(t, "/sessions", "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\"}")).at("/data/sessionId").asLong();
        String log = "{\"targetType\":\"SESSION\",\"targetId\":" + session + "}";

        // 여러 장면을 이어서 재생해도 한 번
        call(t, "/view-logs", log).andExpect(status().isCreated());
        call(t, "/view-logs", log).andExpect(status().isCreated());
        assertThat(rows(session)).isEqualTo(1);

        // 시간이 지나 다시 보면 센다. 2026-01-05는 월요일
        String[] at = {"2026-01-05 00:00:00", "2026-01-11 23:59:59", "2026-01-12 00:00:00"};
        jdbc.update("update view_logs set viewed_at = ? where session_id = ?", Timestamp.valueOf(at[0]), session);
        call(t, "/view-logs", log).andExpect(status().isCreated());
        assertThat(rows(session)).isEqualTo(2);
        jdbc.update("update view_logs set viewed_at = ? where session_id = ? and viewed_at > ?", Timestamp.valueOf(at[1]), session, Timestamp.valueOf(at[0]));
        call(t, "/view-logs", log).andExpect(status().isCreated());
        jdbc.update("update view_logs set viewed_at = ? where session_id = ? and viewed_at > ?", Timestamp.valueOf(at[2]), session, Timestamp.valueOf(at[1]));

        views(t, pet, "WEEK").andExpect(status().isOk())
            .andExpect(jsonPath("$.data.points.length()").value(2))
            .andExpect(jsonPath("$.data.points[0].date").value("2026-01-05"))
            .andExpect(jsonPath("$.data.points[0].count").value(2))
            .andExpect(jsonPath("$.data.points[1].date").value("2026-01-12"))
            .andExpect(jsonPath("$.data.points[1].count").value(1));
        views(t, pet, "DAY").andExpect(jsonPath("$.data.points.length()").value(3));
        views(t, other, "WEEK").andExpect(jsonPath("$.data.points.length()").value(0));
        views(t, pet, "MONTH").andExpect(status().isBadRequest());

        // 다른 가구의 세션과 아이는 없는 것으로 답한다
        String stranger = login("viewlog-other@example.com");
        call(stranger, "/view-logs", log).andExpect(status().isNotFound());
        views(stranger, pet, "WEEK").andExpect(status().isNotFound());
        call(t, "/view-logs", "{\"targetId\":" + session + "}").andExpect(status().isBadRequest());
        assertThat(rows(session)).isEqualTo(3);

        // 세션을 지우면 함께 지워진다
        jdbc.update("delete from session_pets where session_id = ?", session);
        jdbc.update("delete from sessions where id = ?", session);
        assertThat(rows(session)).isZero();
    }
}
