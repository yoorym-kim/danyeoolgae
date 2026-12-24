package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.service.DataCleanup;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Z001 화면에서 찾은 물건을 구역으로 제안한다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.storage.type=local", "app.retention.initial-delay-ms=3600000",
    "spring.datasource.url=jdbc:h2:mem:zonesuggest;MODE=PostgreSQL"})
class ZoneSuggestionTest {
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 0, 1};
    private static final String LOGIN_VALUE = "Aa1!" + java.util.UUID.randomUUID();
    private static final String SOFA = "{\"zones\":[{\"name\":\"소파\",\"polygon\":[[0.1,0.1],[0.5,0.1],[0.5,0.6],[0.1,0.6]]}]}";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataCleanup cleanup;

    private record Reply(int status, JsonNode body) {
        JsonNode data() { return body.path("data"); }
        String code() { return body.path("code").asText(); }
    }
    private record Home(String token, String scene) {}

    private Reply send(MockHttpServletRequestBuilder req, String json) throws Exception {
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        var res = mvc.perform(req).andReturn().getResponse();
        return new Reply(res.getStatus(), om.readTree(res.getContentAsString(StandardCharsets.UTF_8)));
    }

    private Reply as(Home h, MockHttpServletRequestBuilder req) throws Exception { return send(req.header("Authorization", "Bearer " + h.token), null); }

    private Reply worker(MockHttpServletRequestBuilder req, String json) throws Exception { return send(req.header("X-Worker-Token", "test-worker-token"), json); }

    private Home home(String email) throws Exception {
        String login = "{\"email\":\"" + email + "\",\"password\":\"" + LOGIN_VALUE + "\"";
        send(post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        String t = send(post("/api/v1/auth/login"), login + "}").data().path("accessToken").asText();
        long scene = send(post("/api/v1/scenes").header("Authorization", "Bearer " + t), "{\"name\":\"거실\"}").data().path("sceneId").asLong();
        return new Home(t, "/api/v1/scenes/" + scene);
    }

    private long ask(Home h, byte[] image) throws Exception {
        Reply r = as(h, post(h.scene + "/zone-suggestions").contentType(MediaType.IMAGE_PNG).content(image));
        assertEquals(202, r.status);
        assertEquals("PENDING", r.data().path("status").asText());
        return r.data().path("suggestionId").asLong();
    }

    private static String internal(long id) { return "/api/v1/internal/zone-suggestions/" + id; }

    private String imageUrl(long id) throws Exception { return worker(get(internal(id)), null).data().path("imageUrl").asText(); }

    private int file(String url) throws Exception { return mvc.perform(get(url)).andReturn().getResponse().getStatus(); }

    @Test
    void Z001_foundZonesAreSuggestedButNotSavedAndTheImageIsDeleted() throws Exception {
        Home h = home("zs1@example.com"), other = home("zs2@example.com");
        long id = ask(h, PNG);
        String message = jdbc.queryForObject("select payload from outbox where type = 'ZONES_REQUESTED' and payload like ?", String.class, "%\"zoneSuggestionId\":" + id + ",%");
        assertEquals(0, om.readTree(message).path("sessionId").asInt(-1)); // 예전 워커는 세션 번호가 없으면 꺼진다
        assertEquals(401, send(get(internal(id)), null).status);
        String url = imageUrl(id);
        assertEquals(200, file(url));

        assertEquals("INVALID_POLYGON", worker(post(internal(id) + "/result"), SOFA.replace("[0.1,0.1],[0.5,0.1],[0.5,0.6]", "[0.1,1.2]")).code());
        assertEquals(200, worker(post(internal(id) + "/result"), SOFA).status);
        assertEquals(404, worker(post(internal(id) + "/result"), SOFA).status);
        assertEquals(404, file(url));
        String mine = h.scene + "/zone-suggestions/" + id;
        JsonNode zone = as(h, get(mine)).data().path("zones").get(0);
        assertEquals("소파", zone.path("name").asText());
        assertEquals("AUTO", zone.path("origin").asText());
        assertEquals(0, as(h, get(h.scene + "/zones")).data().size());
        assertEquals(404, as(other, get(mine)).status);
        assertEquals(404, as(other, get(other.scene + "/zone-suggestions/" + id)).status);
        assertEquals(404, as(other, post(h.scene + "/zone-suggestions").content(PNG)).status);
    }

    @Test
    void Z001_storedSceneImageIsUsedAndKept() throws Exception {
        Home h = home("zs3@example.com");
        assertEquals("SCENE_IMAGE_REQUIRED", as(h, post(h.scene + "/zone-suggestions")).code());
        String stored = as(h, put(h.scene + "/image").contentType(MediaType.IMAGE_PNG).content(PNG)).data().path("imageUrl").asText();
        long id = ask(h, new byte[0]);
        assertEquals(stored, imageUrl(id));
        assertEquals(200, worker(post(internal(id) + "/failure"), null).status);
        assertEquals("FAILED", as(h, get(h.scene + "/zone-suggestions/" + id)).data().path("status").asText());
        assertEquals(200, file(stored));
        jdbc.update("update zone_suggestions set created_at = dateadd('HOUR', -30, created_at) where id = ?", id);
        cleanup.run();
        assertEquals(200, file(stored));
        assertEquals(404, as(h, get(h.scene + "/zone-suggestions/" + id)).status);
    }

    @Test
    void Z001_unansweredImagesAreDeletedWithTimeOrWithTheAccount() throws Exception {
        Home h = home("zs4@example.com");
        long old = ask(h, PNG), left = ask(h, PNG);
        String oldUrl = imageUrl(old), leftUrl = imageUrl(left);
        jdbc.update("update zone_suggestions set created_at = dateadd('HOUR', -30, created_at) where id = ?", old);
        cleanup.run();
        assertEquals(404, file(oldUrl));
        assertEquals(200, file(leftUrl));
        assertEquals(200, send(delete("/api/v1/users/me").header("Authorization", "Bearer " + h.token), "{\"password\":\"" + LOGIN_VALUE + "\"}").status);
        assertEquals(404, file(leftUrl));
        assertEquals(404, worker(get(internal(left)), null).status);
    }

    @Test
    void Z001_dailyLimitPerHousehold() throws Exception {
        Home h = home("zs5@example.com");
        for (int i = 0; i < 20; i++) ask(h, PNG);
        assertEquals("SUGGESTION_LIMIT", as(h, post(h.scene + "/zone-suggestions").contentType(MediaType.IMAGE_PNG).content(PNG)).code());
    }
}
