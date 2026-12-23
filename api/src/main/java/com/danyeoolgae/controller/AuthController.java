package com.danyeoolgae.controller;

import com.danyeoolgae.infra.kakao.KakaoLogin;
import com.danyeoolgae.service.AuthService;
import com.danyeoolgae.service.EmailCodes;

import com.danyeoolgae.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService auth;
    private final EmailCodes emailCodes;
    private final KakaoLogin kakao;

    public AuthController(AuthService auth, EmailCodes emailCodes, KakaoLogin kakao) {
        this.auth = auth;
        this.emailCodes = emailCodes;
        this.kakao = kakao;
    }

    public record SignupRequest(
        @NotBlank @Email String email,
        @NotBlank @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,}$") String password,
        @Size(min = 2, max = 12) @Pattern(regexp = ".*\\S.*") String nickname, // 비우면 가입 뒤 PATCH /users/me로 받는다
        @Schema(nullable = true, description = "options의 emailVerification이 true일 때 메일로 받은 코드") String emailCode) {}
    public record EmailCodeRequest(@NotBlank @Email String email) {}
    public record KakaoRequest(@NotBlank String code) {}
    /** 서버에 설정한 로그인 방법. kakao가 null이면 버튼을 보이지 않는다. */
    public record AuthOptions(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean emailVerification,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) KakaoOption kakao) {}
    public record KakaoOption(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String clientId,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String redirectUri) {}
    public record LoginRequest(@NotBlank String email, @NotBlank String password) {}
    public record TokenRequest(@NotBlank String refreshToken) {}

    @GetMapping("/options")
    public ApiResponse<AuthOptions> options() {
        return ApiResponse.ok(new AuthOptions(emailCodes.enabled(),
            kakao.enabled() ? new KakaoOption(kakao.clientId(), kakao.redirectUri()) : null));
    }

    @PostMapping("/email-code")
    public ApiResponse<Void> emailCode(@Valid @RequestBody EmailCodeRequest r) {
        auth.sendEmailCode(r.email());
        return ApiResponse.ok(null);
    }

    @PostMapping("/kakao")
    public ApiResponse<AuthService.Tokens> kakao(@Valid @RequestBody KakaoRequest r) {
        return ApiResponse.ok(auth.kakaoLogin(kakao.idOf(r.code())));
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AuthService.Signed> signup(@Valid @RequestBody SignupRequest r) {
        return ApiResponse.ok(auth.signup(r.email(), r.password(), r.nickname(), r.emailCode()));
    }

    @PostMapping("/login")
    public ApiResponse<AuthService.Tokens> login(@Valid @RequestBody LoginRequest r) {
        return ApiResponse.ok(auth.login(r.email(), r.password()));
    }

    @PostMapping("/refresh")
    public ApiResponse<AuthService.Tokens> refresh(@Valid @RequestBody TokenRequest r) {
        return ApiResponse.ok(auth.refresh(r.refreshToken()));
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(@Valid @RequestBody TokenRequest r) {
        auth.logout(r.refreshToken());
        return ApiResponse.ok(null);
    }
}
