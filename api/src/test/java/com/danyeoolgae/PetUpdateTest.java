package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** P003 반려견 정보 수정. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PetUpdateTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;

    private record Reply(int status, JsonNode body) {
        JsonNode data() { return body.path("data"); }
        String code() { return body.path("code").asText(); }
    }

    private Reply send(String token, MockHttpServletRequestBuilder req, String json) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        var res = mvc.perform(req).andReturn().getResponse();
        return new Reply(res.getStatus(), om.readTree(res.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private String token(String email) throws Exception {
        String login = "{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"";
        send(null, post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        return send(null, post("/api/v1/auth/login"), login + "}").data().path("accessToken").asText();
    }

    private long pet(String token) throws Exception {
        return send(token, post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\",\"breed\":\"푸들\",\"birthDate\":\"2022-05-01\","
            + "\"ageYears\":4,\"weightKg\":5.5,\"neutered\":true}").data().path("petId").asLong();
    }

    private JsonNode expected(long id, String name, String breed, String birthDate, String weight, String neutered) throws Exception {
        return om.readTree("{\"petId\":" + id + ",\"name\":" + name + ",\"species\":\"DOG\",\"breed\":" + breed + ",\"birthDate\":" + birthDate
            + ",\"ageYears\":4,\"weightKg\":" + weight + ",\"neutered\":" + neutered + ",\"photoUrl\":null,\"deleted\":false,\"sex\":null}");
    }

    @Test
    void P003_onlySentFieldsChangeAndExplicitNullClears() throws Exception {
        String t = token("pu1@example.com");
        long id = pet(t);
        String url = "/api/v1/pets/" + id;

        Reply renamed = send(t, patch(url), "{\"name\":\"콩이\"}");
        assertEquals(200, renamed.status);
        assertEquals(expected(id, "\"콩이\"", "\"푸들\"", "\"2022-05-01\"", "5.5", "true"), renamed.data());
        assertEquals(renamed.data(), send(t, get(url), null).data());

        Reply changed = send(t, patch(url), "{\"breed\":\"말티즈\",\"birthDate\":\"2021-01-02\",\"weightKg\":4,\"neutered\":false}");
        assertEquals(expected(id, "\"콩이\"", "\"말티즈\"", "\"2021-01-02\"", "4.0", "false"), changed.data());
        assertEquals(changed.data(), send(t, get(url), null).data());

        Reply cleared = send(t, patch(url), "{\"breed\":null,\"birthDate\":null,\"weightKg\":null,\"neutered\":null}");
        assertEquals(expected(id, "\"콩이\"", "null", "null", "null", "null"), cleared.data());
        assertEquals(cleared.data(), send(t, get(url), null).data());

        assertEquals(cleared.data(), send(t, patch(url), "{}").data());
    }

    @Test
    void P003_invalidValuesAreRejectedAndNothingChanges() throws Exception {
        String t = token("pu2@example.com");
        long id = pet(t);
        String url = "/api/v1/pets/" + id;
        JsonNode before = send(t, get(url), null).data();
        for (String body : new String[] {
                "{\"name\":null}", "{\"name\":\"\"}", "{\"name\":\"   \"}", "{\"name\":\"" + "가".repeat(21) + "\"}",
                "{\"breed\":\"" + "가".repeat(51) + "\"}", "{\"weightKg\":0}", "{\"weightKg\":100.1}",
                "{\"birthDate\":\"2022-13-01\"}", "{\"neutered\":\"maybe\"}", "{\"breed\":\"말티즈\",\"name\":null}", "[]"}) {
            Reply r = send(t, patch(url), body);
            assertEquals(400, r.status, body);
            assertEquals("INVALID_INPUT", r.code(), body);
        }
        assertEquals(before, send(t, get(url), null).data());
    }

    @Test
    void P003_otherHouseholdGetsNotFound() throws Exception {
        String mine = token("pu3@example.com");
        String other = token("pu4@example.com");
        long id = pet(mine);
        Reply r = send(other, patch("/api/v1/pets/" + id), "{\"name\":\"남의것\"}");
        assertEquals(404, r.status);
        assertEquals("PET_NOT_FOUND", r.code());
        assertEquals("보리", send(mine, get("/api/v1/pets/" + id), null).data().path("name").asText());
    }

    @Test
    void P001_sexAndNameRule() throws Exception {
        String t = token("pu5@example.com");
        String url = "/api/v1/pets/" + send(t, post("/api/v1/pets"), "{\"name\":\"Coco 2\",\"species\":\"DOG\",\"sex\":\"FEMALE\"}").data().path("petId").asLong();
        assertEquals("FEMALE", send(t, get(url), null).data().path("sex").asText());
        assertEquals("MALE", send(t, patch(url), "{\"sex\":\"MALE\"}").data().path("sex").asText());
        assertEquals("MALE", send(t, patch(url), "{\"breed\":\"푸들\"}").data().path("sex").asText());
        assertEquals(true, send(t, patch(url), "{\"sex\":null}").data().path("sex").isNull());
        assertEquals(400, send(t, patch(url), "{\"sex\":\"수컷\"}").status);
        assertEquals(400, send(t, patch(url), "{\"name\":\"보리♥\"}").status);
        assertEquals(400, send(t, post("/api/v1/pets"), "{\"name\":\"<b>\",\"species\":\"DOG\"}").status);
    }

    @Test
    void P003_openApiMarksRequiredAndNullable() throws Exception {
        JsonNode schemas = send(null, get("/api/v1/docs"), null).body.at("/components/schemas");
        assertEquals(Set.of("petId", "name", "species", "breed", "birthDate", "ageYears", "weightKg", "neutered", "photoUrl", "deleted", "sex"),
            required(schemas, "PetProfile"));
        for (String f : new String[] {"breed", "birthDate", "ageYears", "weightKg", "neutered", "photoUrl", "sex"}) {
            assertEquals(true, schemas.at("/PetProfile/properties/" + f + "/nullable").asBoolean(), f);
        }
        Set<String> fields = new HashSet<>();
        schemas.at("/UpdatePetRequest/properties").fieldNames().forEachRemaining(fields::add);
        assertEquals(Set.of("name", "breed", "birthDate", "weightKg", "neutered", "sex"), fields);
        assertEquals(Set.of(), required(schemas, "UpdatePetRequest"));
    }

    private Set<String> required(JsonNode schemas, String name) {
        Set<String> out = new HashSet<>();
        schemas.at("/" + name + "/required").forEach(n -> out.add(n.asText()));
        return out;
    }
}
