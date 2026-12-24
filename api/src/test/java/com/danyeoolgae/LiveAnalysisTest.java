package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.danyeoolgae.infra.queue.FakeAnalysisQueue;
import com.danyeoolgae.global.scheduler.OutboxPublisher;
import com.danyeoolgae.infra.storage.FakeVideoStorage;
import com.danyeoolgae.repository.AnalysisResultRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** S004 서버 기준 이어올리기, S007 다시 분석, V005 실시간 상태. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LiveAnalysisTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxPublisher publisher;
    @Autowired FakeAnalysisQueue queue;
    @Autowired FakeVideoStorage storage;
    @Autowired AnalysisResultRepository results;

    private JsonNode body(ResultActions a) throws Exception { return om.readTree(a.andReturn().getResponse().getContentAsString()); }
    private ResultActions as(String t, MockHttpServletRequestBuilder b, String json) throws Exception {
        return mvc.perform(b.header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json));
    }
    private ResultActions worker(MockHttpServletRequestBuilder b, String json) throws Exception {
        return mvc.perform(b.header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON).content(json));
    }
    private String user(String name) throws Exception {
        String cred = "\"email\":\"" + name + "@example.com\",\"password\":\"Passw0rd!\"";
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content("{" + cred + ",\"nickname\":\"준호\"}")).andExpect(status().isCreated());
        return body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{" + cred + "}"))).at("/data/accessToken").asText();
    }
    private long planned(String t) throws Exception {
        long scene = body(as(t, post("/api/v1/scenes"), "{\"name\":\"거실\"}")).at("/data/sceneId").asLong();
        long pet = body(as(t, post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}")).at("/data/petId").asLong();
        return body(as(t, post("/api/v1/sessions"), "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\"}")).at("/data/sessionId").asLong();
    }
    private long ended(String t) throws Exception {
        long id = planned(t);
        String base = "/api/v1/sessions/" + id + "/upload";
        String up = body(as(t, post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}")).at("/data/uploadId").asText();
        as(t, post(base + "/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(up, 1) + "\"}]}").andExpect(status().isOk());
        return id;
    }
    private String result(int doorSec) {
        return "{\"idempotencyKey\":\"%s\",\"modelVersion\":\"v1\",\"durationSec\":600,\"tracks\":[{\"trackId\":1,\"distance\":1,\"turns\":1}],"
            + "\"events\":[{\"trackId\":1,\"type\":\"STATE\",\"label\":\"PACING\",\"startSec\":0,\"endSec\":" + doorSec + ",\"zone\":\"현관\"}],"
            + "\"placeStats\":[{\"trackId\":1,\"zone\":\"현관\",\"seconds\":" + doorSec + "}]}";
    }

    @Test
    void uploadedPartsComeFromStorage() throws Exception {
        String t = user("live1");
        long id = planned(t);
        String base = "/api/v1/sessions/" + id + "/upload";
        as(t, get(base), "").andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("UPLOAD_NOT_FOUND"));
        String up = body(as(t, post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":31457280}")).at("/data/uploadId").asText();
        as(t, get(base), "").andExpect(status().isOk()).andExpect(jsonPath("$.data.uploadedParts").isEmpty()).andExpect(jsonPath("$.data.nextPart").value(1));
        storage.uploaded.put(up, 2);
        as(t, get(base), "").andExpect(jsonPath("$.data.uploadId").value(up)).andExpect(jsonPath("$.data.totalParts").value(3))
            .andExpect(jsonPath("$.data.uploadedParts[1].partNumber").value(2))
            .andExpect(jsonPath("$.data.uploadedParts[1].etag").value(FakeVideoStorage.etagOf(up, 2))).andExpect(jsonPath("$.data.nextPart").value(3));
        storage.uploaded.put(up, 3);
        as(t, get(base), "").andExpect(jsonPath("$.data.nextPart").isEmpty());
        as(user("live1b"), get(base), "").andExpect(status().isNotFound());
        as(t, delete(base), "").andExpect(status().isOk());
        as(t, get(base), "").andExpect(status().isNotFound());
    }

    @Test
    void reanalyzeReplacesResultEvenWithSameModel() throws Exception {
        String t = user("live2");
        long id = ended(t);
        String in = "/api/v1/internal/sessions/" + id, re = "/api/v1/sessions/" + id + "/reanalyze";
        as(t, post(re), "").andExpect(status().isConflict());
        worker(post(in + "/analysis-start"), "").andExpect(status().isOk());
        worker(post(in + "/analysis-result"), result(60).formatted("live2")).andExpect(jsonPath("$.data.duplicate").value(false));
        publisher.publishPending();
        long before = queue.messages().stream().filter(m -> m.contains("\"sessionId\":" + id + ",")).count();

        as(t, post(re), "").andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("ENDED"));
        as(t, post(re), "").andExpect(status().isConflict()); // 두 번 눌러도 한 번만 보낸다
        publisher.publishPending();
        assertEquals(before + 1, queue.messages().stream().filter(m -> m.contains("\"sessionId\":" + id + ",")).count());
        worker(post(in + "/analysis-start"), "").andExpect(status().isOk());
        worker(post(in + "/analysis-result"), result(300).formatted("live2")).andExpect(jsonPath("$.data.duplicate").value(false));
        worker(post(in + "/analysis-result"), result(300).formatted("live2")).andExpect(jsonPath("$.data.duplicate").value(true));
        assertEquals(1, results.findBySessionId(id).size());
        as(t, get("/api/v1/sessions/" + id + "/report"), "").andExpect(jsonPath("$.data.charts.zoneStay[0].seconds").value(300));
    }

    @Test
    void failedReanalysisKeepsPreviousReport() throws Exception {
        String t = user("live3");
        long id = ended(t);
        String in = "/api/v1/internal/sessions/" + id, re = "/api/v1/sessions/" + id + "/reanalyze";
        worker(post(in + "/analysis-start"), "");
        worker(post(in + "/analysis-failure"), "{\"reason\":\"x\",\"attempt\":3}").andExpect(jsonPath("$.data.status").value("FAILED"));
        as(t, post(re), "").andExpect(status().isAccepted()); // 실패한 분석도 영상을 다시 올리지 않고 다시 한다
        worker(post(in + "/analysis-start"), "");
        worker(post(in + "/analysis-result"), result(60).formatted("live3")).andExpect(status().isOk());

        as(t, post(re), "").andExpect(status().isAccepted());
        worker(post(in + "/analysis-start"), "");
        worker(post(in + "/analysis-failure"), "{\"reason\":\"x\",\"attempt\":3}").andExpect(jsonPath("$.data.status").value("ANALYZED"));
        as(t, get("/api/v1/sessions/" + id + "/report"), "").andExpect(status().isOk()).andExpect(jsonPath("$.data.charts.zoneStay[0].seconds").value(60));

        as(user("live3b"), post(re), "").andExpect(status().isNotFound());
        jdbc.update("update sessions set files_deleted_at = created_at where id = ?", id);
        as(t, post(re), "").andExpect(status().isGone()).andExpect(jsonPath("$.code").value("VIDEO_EXPIRED"));
    }

    @Test
    void streamSendsOnlyToTheHousehold() throws Exception {
        mvc.perform(get("/api/v1/stream/events")).andExpect(status().isUnauthorized());
        String t = user("live4");
        MvcResult mine = as(t, get("/api/v1/stream/events"), "").andExpect(request().asyncStarted()).andReturn();
        MvcResult other = as(user("live4b"), get("/api/v1/stream/events"), "").andReturn();
        long id = ended(t);
        String in = "/api/v1/internal/sessions/" + id;
        worker(post(in + "/analysis-start"), "");
        worker(put(in + "/progress"), "{\"progress\":0.4}");
        worker(post(in + "/analysis-result"), result(60).formatted("live4"));

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            while (!text(mine).contains("alert.created") || !text(mine).contains("ANALYZED")) Thread.sleep(20);
        });
        String got = text(mine);
        assertTrue(got.indexOf("ENDED") < got.indexOf("\"status\":\"ANALYZING\",\"progress\":0.4"));
        assertTrue(got.indexOf("0.4") < got.indexOf("ANALYZED"));
        assertFalse(text(other).contains("event:"));
    }

    private static String text(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
}
