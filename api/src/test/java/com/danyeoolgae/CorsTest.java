package com.danyeoolgae;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** C006 화면과 API의 주소가 다른 배포 환경에서 화면 주소만 API를 부를 수 있다. */
@SpringBootTest(properties = "app.public-url=https://front.example")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CorsTest {
    @Autowired MockMvc mvc;

    private ResultActions preflight(String origin) throws Exception {
        return mvc.perform(options("/api/v1/pets/1").header("Origin", origin)
            .header("Access-Control-Request-Method", "PATCH").header("Access-Control-Request-Headers", "authorization,content-type"));
    }

    @Test
    void c006_onlyFrontOriginIsAllowed() throws Exception {
        preflight("https://front.example").andExpect(status().isOk())
            .andExpect(header().string("Access-Control-Allow-Origin", "https://front.example"));
        preflight("https://other.example").andExpect(status().isForbidden());
    }
}
