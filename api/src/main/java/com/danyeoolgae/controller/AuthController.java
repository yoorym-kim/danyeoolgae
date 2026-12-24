package com.danyeoolgae.controller;

import com.danyeoolgae.infra.kakao.KakaoLogin;
import com.danyeoolgae.service.AuthService;
import com.danyeoolgae.service.EmailCodes;

import com.danyeoolgae.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    static final String PASSWORD = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,}$";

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
        @NotBlank @Pattern(regexp = PASSWORD) String password,
        @Size(min = 2, max = 12) @Pattern(regexp = ".*\\S.*") String nickname, // 비우면 가입 뒤 PATCH /users/me로 받는다
        @Schema(nullable = true, description = "options의 emailVerification이 true일 때 메일로 받은 코드") String emailCode,
        @Schema(nullable = true, description = "이용약관에 동의했으면 true. 동의한 시각을 남긴다") @AssertTrue Boolean termsAgreed) {}
    public record EmailCodeRequest(@NotBlank @Email String email) {}
    public record VerifyEmailCodeRequest(@NotBlank @Email String email, @NotBlank String code) {}
    public record KakaoRequest(@NotBlank String code) {}
    public record KakaoSignupRequest(@NotBlank String signupToken, @NotNull @AssertTrue Boolean termsAgreed) {}
    /** 처음 온 계정이면 signupToken만, 가입한 계정이면 나머지만 있다. */
    public record KakaoTokens(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String accessToken,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String refreshToken,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long expiresIn,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "약관 동의와 함께 /auth/kakao/signup으로 보낸다. 30분 동안 쓸 수 있다") String signupToken) {}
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
    public ApiResponse<EmailCodes.Sent> emailCode(@Valid @RequestBody EmailCodeRequest r) {
        return ApiResponse.ok(auth.sendEmailCode(r.email()));
    }

    /** 코드가 맞는지 먼저 확인한다. 가입할 때 같은 코드를 한 번 더 보낸다. */
    @PostMapping("/email-code/verify")
    public ApiResponse<EmailCodes.Verified> verifyEmailCode(@Valid @RequestBody VerifyEmailCodeRequest r) {
        return ApiResponse.ok(emailCodes.verify(EmailCodes.Purpose.SIGNUP, r.email(), r.code()));
    }

    @PostMapping("/kakao")
    public ApiResponse<KakaoTokens> kakao(@Valid @RequestBody KakaoRequest r) {
        KakaoLogin.Account a = kakao.accountOf(r.code());
        AuthService.KakaoResult k = auth.kakaoLogin(a.id(), a.email());
        AuthService.Tokens t = k.tokens();
        return ApiResponse.ok(t == null ? new KakaoTokens(null, null, 0, k.signupToken()) : new KakaoTokens(t.accessToken(), t.refreshToken(), t.expiresIn(), null));
    }

    @PostMapping("/kakao/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AuthService.Tokens> kakaoSignup(@Valid @RequestBody KakaoSignupRequest r) {
        return ApiResponse.ok(auth.kakaoSignup(r.signupToken()));
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AuthService.Signed> signup(@Valid @RequestBody SignupRequest r) {
        return ApiResponse.ok(auth.signup(r.email(), r.password(), r.nickname(), r.emailCode(), r.termsAgreed() != null));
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
