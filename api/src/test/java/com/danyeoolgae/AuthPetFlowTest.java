package com.danyeoolgae;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthPetFlowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;

    private String json(String s) { return s; }

    private JsonNode body(org.springframework.test.web.servlet.ResultActions a) throws Exception {
        return om.readTree(a.andReturn().getResponse().getContentAsString());
    }

    private String signupAndLogin(String email) throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
            .content(json("{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\",\"nickname\":\"준호\"}")))
            .andExpect(status().isCreated());
        return body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json("{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"}")))
            .andExpect(status().isOk())).at("/data/accessToken").asText();
    }

    @Test
    void signupLoginHouseholdPetFlow() throws Exception {
        String token = signupAndLogin("a@example.com");

        mvc.perform(get("/api/v1/households/me").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.members[0].role").value("OWNER"));

        mvc.perform(post("/api/v1/pets").header("Authorization", "Bearer " + token)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json("{\"name\":\"보리\",\"species\":\"DOG\",\"breed\":\"말티즈\",\"weightKg\":4.2}")))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.name").value("보리"));

        mvc.perform(get("/api/v1/pets").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(1));
    }

    @Test
    void duplicateEmailAndBadPasswordAndNoToken() throws Exception {
        signupAndLogin("b@example.com");
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
            .content(json("{\"email\":\"b@example.com\",\"password\":\"Passw0rd!\",\"nickname\":\"준호\"}")))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_DUPLICATED"));
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
            .content(json("{\"email\":\"c@example.com\",\"password\":\"weak\",\"nickname\":\"준호\"}")))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mvc.perform(get("/api/v1/pets")).andExpect(status().isUnauthorized());
    }

    @Test
    void otherHouseholdCannotSeePet() throws Exception {
        String t1 = signupAndLogin("d@example.com");
        String t2 = signupAndLogin("e@example.com");
        long petId = body(mvc.perform(post("/api/v1/pets").header("Authorization", "Bearer " + t1)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json("{\"name\":\"콩이\",\"species\":\"DOG\"}")))).at("/data/petId").asLong();
        mvc.perform(get("/api/v1/pets/" + petId).header("Authorization", "Bearer " + t2))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PET_NOT_FOUND"));
    }

    @Test
    void refreshRotatesAndLogoutRevokes() throws Exception {
        signupAndLogin("f@example.com");
        JsonNode login = body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json("{\"email\":\"f@example.com\",\"password\":\"Passw0rd!\"}"))));
        String r1 = login.at("/data/refreshToken").asText();
        String r2 = body(mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
            .content(json("{\"refreshToken\":\"" + r1 + "\"}"))).andExpect(status().isOk()))
            .at("/data/refreshToken").asText();
        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
            .content(json("{\"refreshToken\":\"" + r1 + "\"}"))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON)
            .content(json("{\"refreshToken\":\"" + r2 + "\"}"))).andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
            .content(json("{\"refreshToken\":\"" + r2 + "\"}"))).andExpect(status().isUnauthorized());
    }
}
