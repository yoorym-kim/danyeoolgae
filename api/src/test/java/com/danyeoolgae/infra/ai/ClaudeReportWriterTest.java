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

    private ClaudeReportWriter writer() {
        return new ClaudeReportWriter("test-key", "test-model", "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @Test
    void sendsFactsAndReadsText() {
        assertEquals("편안했어요.", writer().write("불안지수: 20점"));
        assertEquals("Bearer test-key", key.get());
        assertEquals("test-model", request.get().path("model").asText());
        assertEquals("low", request.get().at("/output_config/effort").asText());
        assertTrue(request.get().toString().contains("불안지수: 20점"));
    }

    @Test
    void refusedCutOffAndErrorAnswersAreNotUsed() {
        for (String r : new String[] {"refusal", "max_tokens"}) {
            reason = r;
            assertThrows(ReportWriter.ReportWriterException.class, () -> writer().write("x"));
        }
        status = 400;
        var e = assertThrows(ReportWriter.ReportWriterException.class, () -> writer().write("x"));
        assertTrue(e.getMessage().contains("400"));
    }

    @Test
    void turnedOffWithoutKeyOrModel() {
        assertFalse(new ClaudeReportWriter("", "m", "").enabled());
        assertFalse(new ClaudeReportWriter("k", "", "").enabled());
        assertTrue(writer().enabled());
    }
}
