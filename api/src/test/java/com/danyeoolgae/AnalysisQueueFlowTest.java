package com.danyeoolgae;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.danyeoolgae.infra.queue.FakeAnalysisQueue;
import com.danyeoolgae.global.scheduler.OutboxPublisher;
import com.danyeoolgae.infra.storage.FakeVideoStorage;
import com.danyeoolgae.entity.Pet;
import com.danyeoolgae.entity.SessionPet;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.SessionPetRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AnalysisQueueFlowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired OutboxPublisher publisher;
    @Autowired FakeAnalysisQueue queue;
    @Autowired PetRepository pets;
    @Autowired SessionPetRepository sessionPets;

    private JsonNode body(ResultActions a) throws Exception { return om.readTree(a.andReturn().getResponse().getContentAsString()); }

    private ResultActions call(String t, String url, String json) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions internal(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b, String json) throws Exception {
        return mvc.perform(b.header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    /** 업로드까지 끝낸 세션(ENDED)을 만든다. */
    private long endedSession(String t) throws Exception {
        long scene = body(call(t, "/api/v1/scenes", "{\"name\":\"거실\"}")).at("/data/sceneId").asLong();
        mvc.perform(put("/api/v1/scenes/" + scene + "/zones").header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON)
            .content("{\"zones\":[{\"name\":\"현관\",\"polygon\":[[0,0],[0.3,0],[0.3,1]]}]}")).andExpect(status().isOk());
        long pet = body(call(t, "/api/v1/pets", "{\"name\":\"보리\",\"species\":\"DOG\"}")).at("/data/petId").asLong();
        long sid = body(call(t, "/api/v1/sessions", "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\"}")).at("/data/sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = body(call(t, base, "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}")).at("/data/uploadId").asText();
        call(t, base + "/complete", "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}").andExpect(status().isOk());
        return sid;
    }

    @Test
    void outboxToQueueToResult() throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"q1@example.com\",\"password\":\"Passw0rd!\",\"nickname\":\"준호\"}"));
        String t = body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"q1@example.com\",\"password\":\"Passw0rd!\"}"))).at("/data/accessToken").asText();
        long sid = endedSession(t);

        publisher.publishPending();
        Assertions.assertTrue(queue.messages().stream().anyMatch(m -> m.contains("\"sessionId\":" + sid) && m.contains("objectKey")));
        int sent = queue.messages().size();
        publisher.publishPending(); // 이미 발행한 이벤트는 다시 보내지 않는다
        Assertions.assertEquals(sent, queue.messages().size());

        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start")).andExpect(status().isUnauthorized());
        internal(post(api + "/analysis-start"), "").andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ANALYZING"))
            .andExpect(jsonPath("$.data.petCount").value(1)).andExpect(jsonPath("$.data.species.length()").value(1))
            .andExpect(jsonPath("$.data.species[0]").value("DOG")).andExpect(jsonPath("$.data.zones[0].name").value("현관"))
            .andExpect(jsonPath("$.data.zones[0].polygon[1][0]").value(0.3)); // Z002 워커가 구역 체류를 계산할 좌표
        internal(post(api + "/analysis-start"), "").andExpect(status().isOk()); // 멱등
        internal(put(api + "/progress"), "{\"progress\":0.4}").andExpect(status().isOk());
        mvc.perform(get("/api/v1/sessions/" + sid).header("Authorization", "Bearer " + t))
            .andExpect(jsonPath("$.data.status").value("ANALYZING")).andExpect(jsonPath("$.data.progress").value(0.4));

        String res = "{\"idempotencyKey\":\"k1\",\"modelVersion\":\"v1\",\"durationSec\":600,\"tracks\":[],\"events\":[],\"placeStats\":[]}";
        internal(post(api + "/analysis-result"), res).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("ANALYZED")).andExpect(jsonPath("$.data.duplicate").value(false));
        internal(post(api + "/analysis-result"), res).andExpect(status().isOk()).andExpect(jsonPath("$.data.duplicate").value(true));
        mvc.perform(get("/api/v1/sessions/" + sid).header("Authorization", "Bearer " + t))
            .andExpect(jsonPath("$.data.modelVersion").value("v1")).andExpect(jsonPath("$.data.progress").value(1.0));
    }

    /** V002 등록 화면은 아직 강아지만 받으므로 고양이는 DB에 직접 넣는다. */
    @Test
    void workerReceivesSpeciesOfMixedSession() throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"q3@example.com\",\"password\":\"Passw0rd!\",\"nickname\":\"준호\"}"));
        String t = body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"q3@example.com\",\"password\":\"Passw0rd!\"}"))).at("/data/accessToken").asText();
        long sid = endedSession(t);
        long household = pets.findById(sessionPets.findBySessionIdIn(java.util.List.of(sid)).get(0).getPetId()).orElseThrow().getHouseholdId();
        for (String name : new String[] {"나비", "치즈"}) {
            Pet cat = pets.save(new Pet(household, name, "CAT", null, null, null, null, null));
            sessionPets.save(new SessionPet(sid, cat.getId()));
        }
        internal(post("/api/v1/internal/sessions/" + sid + "/analysis-start"), "").andExpect(status().isOk())
            .andExpect(jsonPath("$.data.petCount").value(3)).andExpect(jsonPath("$.data.species.length()").value(2))
            .andExpect(jsonPath("$.data.species[0]").value("CAT")).andExpect(jsonPath("$.data.species[1]").value("DOG"));
        call(t, "/api/v1/pets", "{\"name\":\"나비\",\"species\":\"CAT\"}").andExpect(status().isBadRequest());
    }

    @Test
    void failureAfterThirdAttemptAndInvalidTransitions() throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"q2@example.com\",\"password\":\"Passw0rd!\",\"nickname\":\"준호\"}"));
        String t = body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"q2@example.com\",\"password\":\"Passw0rd!\"}"))).at("/data/accessToken").asText();
        long sid = endedSession(t);
        String api = "/api/v1/internal/sessions/" + sid;
        // 시작 전에는 결과를 받을 수 없다
        internal(post(api + "/analysis-result"), "{\"idempotencyKey\":\"k2\",\"modelVersion\":\"v1\",\"durationSec\":600}").andExpect(status().isConflict());
        internal(post(api + "/analysis-start"), "");
        internal(post(api + "/analysis-failure"), "{\"reason\":\"oom\",\"attempt\":1}").andExpect(jsonPath("$.data.status").value("ANALYZING"));
        internal(post(api + "/analysis-failure"), "{\"reason\":\"oom\",\"attempt\":3}").andExpect(jsonPath("$.data.status").value("FAILED"));
        // 실패한 세션은 다시 시작할 수 있다(재처리)
        internal(post(api + "/analysis-start"), "").andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ANALYZING"));
        internal(put(api + "/progress"), "{\"progress\":2}").andExpect(status().isBadRequest());
        internal(put("/api/v1/internal/sessions/999999/progress"), "{\"progress\":0.5}").andExpect(status().isNotFound());
    }
}
