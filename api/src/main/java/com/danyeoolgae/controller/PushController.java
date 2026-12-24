package com.danyeoolgae.controller;

import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.infra.push.WebPush;
import com.danyeoolgae.service.PushService;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** N007 이 브라우저로 푸시 알림 받기. */
@RestController
@RequestMapping("/api/v1/push-subscriptions")
public class PushController {
    private final PushService service;
    private final WebPush push;

    public PushController(PushService service, WebPush push) {
        this.service = service;
        this.push = push;
    }

    public record PushKey(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "브라우저가 구독할 때 쓰는 공개 키(base64url). 서버에서 꺼져 있으면 null") String publicKey) {}
    public record Subscribe(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String endpoint,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "base64url") String p256dh,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "base64url") String auth) {}
    public record Subscribed(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long subscriptionId) {}

    @GetMapping("/key")
    public ApiResponse<PushKey> key() { return ApiResponse.ok(new PushKey(push.publicKey())); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Subscribed> subscribe(@AuthenticationPrincipal Long userId, @RequestBody Subscribe r) {
        return ApiResponse.ok(new Subscribed(service.subscribe(userId, r.endpoint(), r.p256dh(), r.auth())));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> unsubscribe(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        service.unsubscribe(userId, id);
        return ApiResponse.ok(null);
    }
}
