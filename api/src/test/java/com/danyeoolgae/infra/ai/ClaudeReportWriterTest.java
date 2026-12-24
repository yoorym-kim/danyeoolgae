package com.danyeoolgae.infra.ai;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** R009 실제 SDK가 보내는 요청과 답을 읽는 방식을 가짜 서버로 확인한다. */
class ClaudeReportWriterTest {
    private final ObjectMapper om = new ObjectMapper();
    private final AtomicReference<JsonNode> request = new AtomicReference<>();
    private final AtomicReference<String> key = new AtomicReference<>();
    private HttpServer server;
    private int status = 200;
    private String reason = "end_turn";

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", x -> {
            request.set(om.readTree(x.getRequestBody()));
            key.set(x.getRequestHeaders().getFirst("Authorization"));
            byte[] body = (status != 200 ? "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",\"message\":\"no\"}}"
                : "{\"id\":\"m\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"test-model\",\"content\":[{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"s\"},"
                + "{\"type\":\"text\",\"text\":\"편안했어요. \",\"citations\":null}],\"stop_reason\":\"" + reason + "\",\"stop_sequence\":null,"
                + "\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}").getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "application/json");
            x.sendResponseHeaders(status, body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        server.start();
    }

    @AfterEach
    void stop() { server.stop(0); }

    private ClaudeClient client() { return new ClaudeClient("test-key", "test-model", "http://127.0.0.1:" + server.getAddress().getPort()); }

    private ClaudeReportWriter writer() {
        return new ClaudeReportWriter(client());
    }

    @Test
    void sendsFactsAndReadsText() {
        assertEquals("편안했어요.", writer().write("불안지수: 20점"));
        assertEquals("Bearer test-key", key.get());
        assertEquals("test-model", request.get().path("model").asText());
        assertEquals("low", request.get().at("/output_config/effort").asText());
        assertTrue(request.get().toString().contains("불안지수: 20점"));
    }

    /** 대화는 정해진 모양으로만 답하게 하고, 지시문과 보호자의 글을 나눠 보낸다. */
    @Test
    void R009_chatAsksForStructuredOutput() {
        assertEquals("편안했어요.", new ClaudeChatAssistant(client()).answer("<보호자말>\n쉬었어요\n</보호자말>"));
        JsonNode format = request.get().at("/output_config/format");
        assertEquals("json_schema", format.path("type").asText());
        assertEquals("low", request.get().at("/output_config/effort").asText());
        assertEquals("[\"reply\",\"corrections\"]", format.at("/schema/required").toString());
        assertFalse(format.at("/schema/additionalProperties").asBoolean(true));
        assertEquals("[\"REST\",\"MOVE\",\"PACING\",\"ABSENT\"]", format.at("/schema/properties/corrections/items/properties/actual/enum").toString());
        assertEquals(1, request.get().path("messages").size());
        assertFalse(request.get().path("system").toString().contains("쉬었어요"));
    }

    @Test
    void refusedCutOffAndErrorAnswersAreNotUsed() {
        for (String r : new String[] {"refusal", "max_tokens"}) {
            reason = r;
            assertThrows(AiException.class, () -> writer().write("x"));
        }
        status = 400;
        var e = assertThrows(AiException.class, () -> writer().write("x"));
        assertTrue(e.getMessage().contains("400"));
    }

    @Test
    void turnedOffWithoutKeyOrModel() {
        assertFalse(new ClaudeReportWriter(new ClaudeClient("", "m", "")).enabled());
        assertFalse(new ClaudeReportWriter(new ClaudeClient("k", "", "")).enabled());
        assertTrue(writer().enabled());
    }
}
