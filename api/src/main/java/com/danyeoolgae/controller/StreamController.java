package com.danyeoolgae.controller;

import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.EventStream;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** V005 분석 상태와 새 알림을 열어 둔 화면에 바로 보낸다. */
@RestController
@RequestMapping("/api/v1/stream")
public class StreamController {
    private final EventStream stream;
    private final CurrentHousehold household;

    public StreamController(EventStream stream, CurrentHousehold household) {
        this.stream = stream;
        this.household = household;
    }

    // 주소에 토큰을 넣지 않도록 화면은 EventSource 대신 fetch로 연다. 주소는 기록에 남기 쉽다
    @Operation(description = "session.status {sessionId, status, progress}, alert.created {type, sessionId}. 15분마다 끊기므로 다시 연결한다")
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@AuthenticationPrincipal Long userId, HttpServletResponse res) {
        res.setHeader("Cache-Control", "no-store");
        return stream.open(userId, household.idOf(userId));
    }

    /** 화면을 닫으면 늘 생기는 일이라 오류로 남기지 않는다. */
    @ExceptionHandler(IOException.class)
    void closed() {}
}
