package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.service.DataCleanup;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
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

/** F002 초대와 수락, F003 구성원 권한, 가족이 있을 때의 탈퇴. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.retention.initial-delay-ms=3600000", "spring.datasource.url=jdbc:h2:mem:household;MODE=PostgreSQL"})
class HouseholdFlowTest {
    private static final String LOGIN_VALUE = "Aa1!" + java.util.UUID.randomUUID();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataCleanup cleanup;

    private record Reply(int status, JsonNode body) {
        JsonNode data() { return body.path("data"); }
        String code() { return body.path("code").asText(); }
    }
    private record Person(String token, long id) {}

    private Reply send(Person p, MockHttpServletRequestBuilder req, Object json) throws Exception {
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsString(json));
        if (p != null) req.header("Authorization", "Bearer " + p.token);
        var res = mvc.perform(req).andReturn().getResponse();
        return new Reply(res.getStatus(), om.readTree(res.getContentAsString(StandardCharsets.UTF_8)));
    }

    private Person person(String email, String nickname) throws Exception {
        Map<String, String> login = Map.of("email", email, "password", LOGIN_VALUE);
        long id = send(null, post("/api/v1/auth/signup"), Map.of("email", email, "password", LOGIN_VALUE, "nickname", nickname)).data().path("userId").asLong();
        return new Person(send(null, post("/api/v1/auth/login"), login).data().path("accessToken").asText(), id);
    }

    private long pet(Person p) throws Exception {
        return send(p, post("/api/v1/pets"), Map.of("name", "보리", "species", "DOG")).data().path("petId").asLong();
    }

    private JsonNode home(Person p) throws Exception { return send(p, get("/api/v1/households/me"), null).data(); }

    private long homeId(Person p) throws Exception { return home(p).path("householdId").asLong(); }

    private String invite(Person owner) throws Exception {
        Reply r = send(owner, post("/api/v1/households/" + homeId(owner) + "/invites"), Map.of());
        assertEquals(201, r.status);
        String url = r.data().path("inviteUrl").asText();
        return "/api/v1/invites/" + url.substring(url.lastIndexOf('/') + 1);
    }

    private String member(Person owner, Person target) throws Exception { return "/api/v1/households/" + homeId(owner) + "/members/" + target.id; }

    private void join(Person owner, Person p) throws Exception { assertEquals(200, send(p, post(invite(owner) + "/accept"), null).status); }

    @Test
    void F002_invitedPersonSeesTheSameRecords() throws Exception {
        Person owner = person("f1@example.com", "준호"), guest = person("f2@example.com", "서연");
        long pet = pet(owner);
        String link = invite(owner);
        // 로그인하기 전에는 누가 초대했는지만 보인다
        JsonNode preview = send(null, get(link), null).data();
        assertEquals("준호", preview.path("inviter").asText());
        assertEquals(2, preview.size());
        assertEquals(401, send(null, post(link + "/accept"), null).status);

        assertEquals(404, send(guest, get("/api/v1/pets/" + pet), null).status);
        assertEquals("MEMBER", send(guest, post(link + "/accept"), null).data().path("role").asText());
        assertEquals(200, send(guest, get("/api/v1/pets/" + pet), null).status);
        assertEquals(2, home(owner).path("members").size());
        assertTrue(send(guest, get("/api/v1/users/me"), null).data().path("onboarded").asBoolean());

        // 한 번만 쓸 수 있다
        Reply again = send(person("f3@example.com", "민지"), post(link + "/accept"), null);
        assertEquals(404, again.status);
        assertEquals("INVITE_NOT_FOUND", again.code());
        assertEquals("ALREADY_MEMBER", send(guest, post(invite(owner) + "/accept"), null).code());
    }

    @Test
    void F002_newLinkReplacesTheOldOneAndExpires() throws Exception {
        Person owner = person("g1@example.com", "준호"), guest = person("g2@example.com", "서연");
        String old = invite(owner), link = invite(owner);
        assertEquals(404, send(null, get(old), null).status);
        jdbc.update("update household_invites set expires_at = ? where household_id = ?", Timestamp.valueOf(LocalDateTime.now().minusDays(1)), homeId(owner));
        assertEquals(410, send(guest, post(link + "/accept"), null).status);
        String invites = "/api/v1/households/" + homeId(owner) + "/invites";
        assertEquals(400, send(owner, post(invites), Map.of("expiresInHours", 169)).status);
        assertEquals(404, send(guest, post(invites), Map.of()).status);
    }

    @Test
    void F002_personWithRecordsOrFamilyCannotJoin() throws Exception {
        Person owner = person("h1@example.com", "준호"), busy = person("h2@example.com", "서연");
        long mine = pet(busy);
        String link = invite(owner);
        assertEquals("HOUSEHOLD_IN_USE", send(busy, post(link + "/accept"), null).code());
        assertEquals(200, send(busy, get("/api/v1/pets/" + mine), null).status);
        // 거절된 초대는 그대로 남아 다른 사람이 쓸 수 있다
        Person guest = person("h3@example.com", "민지");
        assertEquals(200, send(guest, post(link + "/accept"), null).status);
        assertEquals("HOUSEHOLD_IN_USE", send(guest, post(invite(busy) + "/accept"), null).code());
    }

    @Test
    void F002_onlyOneOfTwoSimultaneousAcceptsWins() throws Exception {
        Person owner = person("i1@example.com", "준호");
        List<Person> guests = List.of(person("i2@example.com", "서연"), person("i3@example.com", "민지"));
        String link = invite(owner);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var calls = guests.stream().map(g -> (Callable<Integer>) () -> send(g, post(link + "/accept"), null).status).toList();
            var statuses = pool.invokeAll(calls).stream().map(f -> {
                try { return f.get(); } catch (Exception e) { throw new IllegalStateException(e); }
            }).sorted().toList();
            assertEquals(List.of(200, 404), statuses);
        }
        assertEquals(2, home(owner).path("members").size());
    }

    @Test
    void F003_memberCanViewButNotDeleteOrInvite() throws Exception {
        Person owner = person("j1@example.com", "준호"), guest = person("j2@example.com", "서연");
        long pet = pet(owner);
        join(owner, guest);
        assertEquals(403, send(guest, delete("/api/v1/pets/" + pet), null).status);
        assertEquals(403, send(guest, post("/api/v1/households/" + homeId(owner) + "/invites"), Map.of()).status);
        assertEquals(403, send(guest, patch(member(owner, guest)), Map.of("role", "OWNER")).status);
        assertEquals(403, send(guest, delete(member(owner, owner)), null).status);
        assertEquals(400, send(owner, patch(member(owner, guest)), Map.of("role", "ADMIN")).status);

        assertEquals("LAST_OWNER", send(owner, patch(member(owner, owner)), Map.of("role", "MEMBER")).code());
        assertEquals("LAST_OWNER", send(owner, delete(member(owner, owner)), null).code());
        assertEquals(200, send(owner, patch(member(owner, guest)), Map.of("role", "OWNER")).status);
        assertEquals(200, send(owner, patch(member(owner, owner)), Map.of("role", "MEMBER")).status);
        assertEquals(403, send(owner, delete("/api/v1/pets/" + pet), null).status);
        assertEquals(200, send(guest, delete("/api/v1/pets/" + pet), null).status);
    }

    @Test
    void F003_removedPersonStartsOverAndSeesNothing() throws Exception {
        Person owner = person("k1@example.com", "준호"), guest = person("k2@example.com", "서연");
        long pet = pet(owner);
        join(owner, guest);
        jdbc.update("insert into notifications(user_id, household_id, type, pet_id, is_read, created_at) values (?, ?, 'BASELINE_DEVIATION', ?, false, now())",
            guest.id, homeId(owner), pet);
        assertEquals(200, send(owner, delete(member(owner, guest)), null).status);
        assertEquals(404, send(guest, get("/api/v1/pets/" + pet), null).status);
        assertEquals(0, send(guest, get("/api/v1/users/me/notifications"), null).data().path("totalElements").asInt());
        assertEquals("OWNER", home(guest).at("/members/0/role").asText());
        assertFalse(send(guest, get("/api/v1/users/me"), null).data().path("onboarded").asBoolean());
        // 다시 초대할 수 있고, 스스로 나갈 수도 있다
        join(owner, guest);
        assertEquals(200, send(guest, delete(member(owner, guest)), null).status);
        assertEquals(1, home(owner).path("members").size());
    }

    @Test
    void M003_withdrawingMemberLeavesFamilyRecords() throws Exception {
        Person owner = person("l1@example.com", "준호"), guest = person("l2@example.com", "서연");
        long pet = pet(owner);
        join(owner, guest);
        Map<String, String> secret = Map.of("password", LOGIN_VALUE);
        assertEquals("LAST_OWNER", send(owner, delete("/api/v1/users/me"), secret).code());
        assertEquals(200, send(owner, get("/api/v1/users/me"), null).status);

        assertEquals(200, send(guest, delete("/api/v1/users/me"), secret).status);
        assertEquals(401, send(guest, get("/api/v1/users/me"), null).status);
        assertEquals(200, send(owner, get("/api/v1/pets/" + pet), null).status);
        assertEquals(1, home(owner).path("members").size());

        cleanup.run();
        assertEquals(1, jdbc.queryForObject("select count(*) from users where id = ?", Integer.class, guest.id));
        jdbc.update("update users set deleted_at = ? where id = ?", Timestamp.valueOf(LocalDateTime.now().minusDays(31)), guest.id);
        cleanup.run();
        assertEquals(0, jdbc.queryForObject("select count(*) from users where id = ?", Integer.class, guest.id));
        assertEquals(1, home(owner).path("members").size());
    }

    @Test
    void F002_checkTellsWhyBeforeJoining() throws Exception {
        Person owner = person("m1@example.com", "준호"), guest = person("m2@example.com", "서연"), busy = person("m3@example.com", "민지");
        pet(busy);
        String link = invite(owner);
        assertEquals(401, send(null, get(link + "/check"), null).status);
        assertEquals("OWN_INVITE", send(owner, get(link + "/check"), null).data().path("blocked").asText());
        assertEquals("OWN_INVITE", send(owner, post(link + "/accept"), null).code());
        assertEquals("HOUSEHOLD_IN_USE", send(busy, get(link + "/check"), null).data().path("blocked").asText());
        assertTrue(send(guest, get(link + "/check"), null).data().path("blocked").isNull());
        assertEquals(200, send(guest, post(link + "/accept"), null).status);
        assertEquals("ALREADY_MEMBER", send(guest, get(invite(owner) + "/check"), null).data().path("blocked").asText());
    }

    @Test
    void F002_nicknamesAreUniqueInOneHousehold() throws Exception {
        Person owner = person("n1@example.com", "준호"), guest = person("n2@example.com", "준호");
        String link = invite(owner), me = "/api/v1/users/me";
        assertEquals("NICKNAME_DUPLICATED", send(guest, get(link + "/check"), null).data().path("blocked").asText());
        assertEquals("NICKNAME_DUPLICATED", send(guest, post(link + "/accept"), null).code());
        assertEquals(200, send(guest, patch(me), Map.of("nickname", "Mina")).status);
        assertEquals(200, send(guest, post(link + "/accept"), null).status);
        assertEquals("NICKNAME_DUPLICATED", send(guest, patch(me), Map.of("nickname", " 준호 ")).code());
        assertEquals("NICKNAME_DUPLICATED", send(owner, patch(me), Map.of("nickname", "mina")).code()); // 대소문자만 다른 것도 같은 별명이다
        assertEquals(200, send(owner, patch(me), Map.of("nickname", "준호")).status); // 그대로 저장해도 된다
        assertEquals("Mina", send(guest, get(me), null).data().path("nickname").asText());
    }
}
