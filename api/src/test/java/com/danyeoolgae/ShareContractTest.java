package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.infra.storage.FakeVideoStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 공유 리포트·링크(E001~E003) 응답 JSON 전체를 고정한다. 토큰 URL과 시각 값만 자리표시자로 바꾼다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ShareContractTest {
    private static final String DISCLAIMER = "기록과 참고 자료이며 전문가 상담을 권고합니다";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired JdbcTemplate jdbc;

    private String token;
    private long pet;
    private long report;

    private JsonNode send(MockHttpServletRequestBuilder req, String json) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return om.readTree(mvc.perform(req).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private JsonNode expected(String data) throws Exception {
        return om.readTree("{\"code\":\"SUCCESS\",\"message\":\"성공\",\"data\":" + data + "}");
    }

    /** 시각 필드는 시간대 표기 없는 형식인지 확인한 뒤 "T"로 바꾼다. null은 그대로 둔다. */
    private void maskTime(JsonNode node, String... fields) {
        for (String f : fields) {
            if (node.path(f).isNull()) continue;
            assertTrue(node.path(f).asText().matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d(:\\d\\d(\\.\\d+)?)?"), f + " " + node);
            ((ObjectNode) node).put(f, "T");
        }
    }

    /** 분석된 세션 1개와 그 기간의 리포트를 만든다. 생성 응답을 돌려준다. */
    private JsonNode seed(String email) throws Exception {
        token = null;
        String login = "{\"email\":\"" + email + "\",\"password\":\"Passw0rd!\"";
        send(post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        token = send(post("/api/v1/auth/login"), login + "}").at("/data/accessToken").asText();
        long scene = send(post("/api/v1/scenes"), "{\"name\":\"거실\"}").at("/data/sceneId").asLong();
        pet = send(post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").at("/data/petId").asLong();
        long sid = send(post("/api/v1/sessions"), "{\"sceneId\":" + scene + ",\"petIds\":[" + pet
            + "],\"mode\":\"UPLOAD\",\"startedAt\":\"2026-03-04T10:00:00\"}").at("/data/sessionId").asLong();
        String base = "/api/v1/sessions/" + sid + "/upload";
        String uploadId = send(post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}").at("/data/uploadId").asText();
        send(post(base + "/complete"), "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}");
        String api = "/api/v1/internal/sessions/" + sid;
        mvc.perform(post(api + "/analysis-start").header("X-Worker-Token", "test-worker-token"));
        mvc.perform(post(api + "/analysis-result").header("X-Worker-Token", "test-worker-token").contentType(MediaType.APPLICATION_JSON)
            .content("{\"idempotencyKey\":\"sc-" + sid + "\",\"modelVersion\":\"v1\",\"durationSec\":600,"
                + "\"events\":[{\"trackId\":1,\"type\":\"STATE\",\"label\":\"LYING\",\"startSec\":0,\"endSec\":600}]}"));
        JsonNode created = send(post("/api/v1/pets/" + pet + "/reports"), "{\"fromDate\":\"2026-03-01\",\"toDate\":\"2026-03-09\"}");
        report = created.at("/data/reportId").asLong();
        return created;
    }

    private static final String TREND = "[{\"weekStart\":\"2026-03-02\",\"sessions\":1,\"avgAnxietyOnsetSec\":null,"
        + "\"avgAnxietyIndex\":0,\"stableRatio\":1.0}]";
    private static final String PERIOD = "\"fromDate\":\"2026-03-01\",\"toDate\":\"2026-03-09\"";

    @Test
    void E001_E002_E003_shareJsonIsFixed() throws Exception {
        JsonNode first = seed("sc1@example.com");
        assertEquals(expected("{\"reportId\":" + report + ",\"status\":\"READY\",\"sessionCount\":1}"), first);
        send(post("/api/v1/pets/" + pet + "/reports"), "{" + PERIOD + "}");

        assertEquals(expected("{\"items\":[{\"reportId\":" + (report + 1) + "," + PERIOD + ",\"sessionCount\":1},"
            + "{\"reportId\":" + report + "," + PERIOD + ",\"sessionCount\":1}],\"page\":0,\"totalElements\":2}"), send(get("/api/v1/pets/" + pet + "/reports"), null));
        assertEquals(expected("{\"items\":[{\"reportId\":" + report + "," + PERIOD + ",\"sessionCount\":1}],\"page\":1,\"totalElements\":2}"),
            send(get("/api/v1/pets/" + pet + "/reports?page=1&size=1"), null));
        assertEquals(expected("{\"reportId\":" + report + ",\"petId\":" + pet + "," + PERIOD + ",\"sessionCount\":1,\"trend\":" + TREND
            + ",\"clips\":[],\"disclaimer\":\"" + DISCLAIMER + "\",\"summary\":null,\"summaryAvailable\":true}"),
            send(get("/api/v1/reports/" + report), null));

        JsonNode link = send(post("/api/v1/reports/" + report + "/share-links"), "{\"expiresInDays\":7,\"scope\":\"SUMMARY\"}");
        long linkId = link.at("/data/linkId").asLong();
        String url = link.at("/data/url").asText();
        String share = url.substring(url.lastIndexOf('/') + 1);
        assertTrue(url.matches("http://localhost:5173/share/[A-Za-z0-9_-]{43}"), url);
        // 서버 시간대와 무관하게 UTC 기준(한국 시각으로 저장하면 9시간 어긋난다)
        var expiresAt = java.time.LocalDateTime.parse(link.at("/data/expiresAt").asText());
        var utcIn7Days = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).plusDays(7);
        assertTrue(java.time.Duration.between(expiresAt, utcIn7Days).abs().toMinutes() < 5, expiresAt.toString());
        ((ObjectNode) link.path("data")).put("url", "U");
        maskTime(link.path("data"), "expiresAt");
        assertEquals(expected("{\"linkId\":" + linkId + ",\"url\":\"U\",\"expiresAt\":\"T\"}"), link);

        JsonNode links = send(get("/api/v1/reports/" + report + "/share-links"), null);
        maskTime(links.at("/data/0"), "expiresAt", "revokedAt", "lastAccessedAt");
        assertEquals(expected("[{\"linkId\":" + linkId + ",\"scope\":\"SUMMARY\",\"expiresAt\":\"T\",\"revokedAt\":null,"
            + "\"accessCount\":0,\"lastAccessedAt\":null}]"), links);

        String owner = token;
        token = null;
        assertEquals(expected("{\"pet\":{\"name\":\"보리\",\"species\":\"DOG\"},\"period\":{\"from\":\"2026-03-01\",\"to\":\"2026-03-09\"},"
            + "\"trend\":" + TREND + ",\"clips\":[],\"disclaimer\":\"" + DISCLAIMER + "\",\"outing\":null,\"summary\":null}"), send(get("/api/v1/share/" + share), null));
        token = owner;
        send(delete("/api/v1/share-links/" + linkId), null);
        links = send(get("/api/v1/reports/" + report + "/share-links"), null);
        maskTime(links.at("/data/0"), "expiresAt", "revokedAt", "lastAccessedAt");
        assertEquals(expected("[{\"linkId\":" + linkId + ",\"scope\":\"SUMMARY\",\"expiresAt\":\"T\",\"revokedAt\":\"T\","
            + "\"accessCount\":1,\"lastAccessedAt\":\"T\"}]"), links);
    }

    /** 이전 코드가 저장해 둔 trend JSON(날짜 단위, 값이 있는 onset 포함)도 그대로 읽힌다. */
    @Test
    void E001_storedTrendJsonIsStillReadable() throws Exception {
        seed("sc2@example.com");
        String stored = "[{\"date\":\"2026-03-04\",\"sessions\":2,\"avgAnxietyOnsetSec\":90,\"avgAnxietyIndex\":40,\"stableRatio\":0.5}]";
        jdbc.update("update share_reports set trend_json = ? where id = ?", stored, report);
        assertEquals(om.readTree(stored), send(get("/api/v1/reports/" + report), null).at("/data/trend"));
    }

    @Test
    void E001_E002_E003_openApiExposesFieldsAndUtcDescription() throws Exception {
        JsonNode schemas = send(get("/api/v1/docs"), null).at("/components/schemas");
        assertFields(schemas, "ReportCreated", "reportId,status,sessionCount");
        assertFields(schemas, "ReportList", "items,page,totalElements");
        assertFields(schemas, "ReportListItem", "reportId,fromDate,toDate,sessionCount");
        assertFields(schemas, "TrendReport", "reportId,petId,fromDate,toDate,sessionCount,trend,clips,disclaimer,summary,summaryAvailable");
        assertFields(schemas, "ShareLinkCreated", "linkId,url,expiresAt");
        assertFields(schemas, "ShareLinkItem", "linkId,scope,expiresAt,revokedAt,accessCount,lastAccessedAt");
        assertFields(schemas, "SharedView", "pet,period,trend,clips,disclaimer,outing,summary");
        assertFields(schemas, "SharedPet", "name,species");
        assertFields(schemas, "Period", "from,to");
        for (String view : new String[] {"TrendReport", "SharedView"}) {
            assertEquals("#/components/schemas/ProgressPoint", schemas.at("/" + view + "/properties/trend/items/$ref").asText());
        }
        for (String field : new String[] {"ShareLinkCreated/properties/expiresAt", "ShareLinkItem/properties/expiresAt",
            "ShareLinkItem/properties/revokedAt", "ShareLinkItem/properties/lastAccessedAt"}) {
            String description = schemas.at("/" + field + "/description").asText();
            assertTrue(description.contains("UTC 기준, 시간대 없음"), field + ": " + description);
        }
    }

    private void assertFields(JsonNode schemas, String name, String fields) {
        java.util.Set<String> actual = new java.util.HashSet<>();
        schemas.at("/" + name + "/properties").fieldNames().forEachRemaining(actual::add);
        assertEquals(java.util.Set.of(fields.split(",")), actual, name);
    }
}
