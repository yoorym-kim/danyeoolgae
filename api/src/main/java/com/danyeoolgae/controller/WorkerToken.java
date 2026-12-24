package com.danyeoolgae.controller;

import com.danyeoolgae.global.exception.ApiException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 워커 전용 API의 공유 키(X-Worker-Token) 확인. */
@Component
class WorkerToken {
    private final byte[] token;

    WorkerToken(@Value("${app.worker.token}") String token) { this.token = token.getBytes(StandardCharsets.UTF_8); }

    void check(String given) {
        boolean ok = given != null && MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), token);
        if (!ok) throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "내부 API 인증에 실패했습니다.");
    }
}
