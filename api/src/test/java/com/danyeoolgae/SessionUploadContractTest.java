package com.danyeoolgae;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.danyeoolgae.infra.storage.FakeVideoStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** 세션 생성·상세(S001 S002)와 업로드(S003) 응답 JSON 전체를 고정한다. 필드가 늘거나 빠지면 실패한다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SessionUploadContractTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;

    private JsonNode send(String t, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, String json) throws Exception {
        if (t != null) req.header("Authorization", "Bearer " + t);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return om.readTree(mvc.perform(req).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private void assertData(String expected, JsonNode response) throws Exception {
        assertEquals(om.readTree("{\"code\":\"SUCCESS\",\"message\":\"성공\",\"data\":" + expected + "}"), response);
    }

    @Test
    void S001_S002_S003_responseJsonIsFixed() throws Exception {
        String login = "{\"email\":\"c1@example.com\",\"password\":\"Passw0rd!\"";
        send(null, post("/api/v1/auth/signup"), login + ",\"nickname\":\"준호\"}");
        String t = send(null, post("/api/v1/auth/login"), login + "}").at("/data/accessToken").asText();
        long scene = send(t, post("/api/v1/scenes"), "{\"name\":\"거실\"}").at("/data/sceneId").asLong();
        long pet = send(t, post("/api/v1/pets"), "{\"name\":\"보리\",\"species\":\"DOG\"}").at("/data/petId").asLong();

        JsonNode created = send(t, post("/api/v1/sessions"), "{\"sceneId\":" + scene + ",\"petIds\":[" + pet + "],\"mode\":\"UPLOAD\",\"startedAt\":\"2026-03-03T10:00:00\"}");
        long sid = created.at("/data/sessionId").asLong();
        assertData("{\"sessionId\":" + sid + ",\"status\":\"PLANNED\"}", created);
        assertData("{\"sessionId\":" + sid + ",\"status\":\"PLANNED\",\"progress\":null,\"mode\":\"UPLOAD\",\"modelVersion\":null,\"startedAt\":\"2026-03-03T10:00:00\",\"needsAssignment\":false,\"petIds\":[" + pet + "],\"petGrades\":[]}",
            send(t, get("/api/v1/sessions/" + sid), null));

        String base = "/api/v1/sessions/" + sid + "/upload";
        JsonNode started = send(t, post(base), "{\"contentType\":\"video/mp4\",\"sizeBytes\":1000}");
        String uploadId = started.at("/data/uploadId").asText();
        assertData("{\"uploadId\":\"" + uploadId + "\",\"partSize\":10485760,\"totalParts\":1}", started);

        JsonNode urls = send(t, post(base + "/part-urls"), "{\"partNumbers\":[1]}");
        String url = urls.at("/data/urls/0/url").asText();
        assertData("{\"urls\":[{\"partNumber\":1,\"url\":\"" + url + "\",\"expiresIn\":900}]}", urls);

        String complete = "{\"parts\":[{\"partNumber\":1,\"etag\":\"" + FakeVideoStorage.etagOf(uploadId, 1) + "\"}]}";
        assertData("{\"sessionId\":" + sid + ",\"status\":\"ENDED\",\"duplicate\":false}", send(t, post(base + "/complete"), complete));
        assertData("{\"sessionId\":" + sid + ",\"status\":\"ENDED\",\"duplicate\":true}", send(t, post(base + "/complete"), complete));
    }

    @Test
    void S001_S002_S003_openApiExposesResponseSchemas() throws Exception {
        JsonNode docs = send(null, get("/api/v1/docs"), null);
        assertSchema(docs, "/api/v1/sessions", "post", "201", "SessionCreated", "sessionId:integer,status:string");
        assertSchema(docs, "/api/v1/sessions/{id}", "get", "200", "SessionDetail",
            "sessionId:integer,status:string,progress:number,mode:string,modelVersion:string,startedAt:string,needsAssignment:boolean,petIds:array,petGrades:array");
        assertSchema(docs, "/api/v1/sessions/{id}/upload", "post", "201", "UploadStarted", "uploadId:string,partSize:integer,totalParts:integer");
        assertSchema(docs, "/api/v1/sessions/{id}/upload/part-urls", "post", "200", "PartUrls", "urls:array");
        assertSchema(docs, "/api/v1/sessions/{id}/upload/complete", "post", "200", "UploadCompleted",
            "sessionId:integer,status:string,duplicate:boolean");
        assertFields(docs, "PartUrl", "partNumber:integer,url:string,expiresIn:integer");
    }

    private void assertSchema(JsonNode docs, String path, String method, String status, String name, String fields) {
        JsonNode content = docs.path("paths").path(path).path(method).path("responses").path(status).path("content");
        String envelope = content.elements().next().at("/schema/$ref").asText();
        assertEquals("#/components/schemas/ApiResponse" + name, envelope);
        assertEquals("#/components/schemas/" + name,
            docs.at("/components/schemas/ApiResponse" + name + "/properties/data/$ref").asText());
        assertFields(docs, name, fields);
    }

    private void assertFields(JsonNode docs, String name, String fields) {
        JsonNode props = docs.at("/components/schemas/" + name + "/properties");
        java.util.Map<String, String> actual = new java.util.HashMap<>();
        props.fields().forEachRemaining(e -> actual.put(e.getKey(), e.getValue().path("type").asText()));
        java.util.Map<String, String> expected = new java.util.HashMap<>();
        for (String f : fields.split(",")) expected.put(f.split(":")[0], f.split(":")[1]);
        assertEquals(expected, actual, name);
    }
}
