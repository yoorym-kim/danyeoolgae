package com.danyeoolgae;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** M001 M002 메일과 카카오를 설정하지 않으면 지금처럼 이메일과 비밀번호만으로 가입하고, 탈퇴에는 비밀번호가 필요하다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthOptionsOffTest {
    @Autowired MockMvc mvc;

    @Test
    void nothingChangesWhenNotConfigured() throws Exception {
        mvc.perform(get("/api/v1/auth/options")).andExpect(jsonPath("$.data.emailVerification").value(false)).andExpect(jsonPath("$.data.kakao").isEmpty());
        mvc.perform(post("/api/v1/auth/kakao").contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"u1\"}")).andExpect(status().isNotFound());
        String body = "{\"email\":\"off1@example.com\",\"password\":\"Passw0rd!\"}";
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated());
        String login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getContentAsString();
        String token = com.jayway.jsonpath.JsonPath.read(login, "$.data.accessToken");
        mvc.perform(delete("/api/v1/users/me").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }
}
