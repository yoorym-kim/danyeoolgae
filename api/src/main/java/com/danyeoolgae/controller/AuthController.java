package com.danyeoolgae.controller;

import com.danyeoolgae.service.AuthService;

import com.danyeoolgae.global.response.ApiResponse;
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

    public AuthController(AuthService auth) { this.auth = auth; }

    public record SignupRequest(
        @NotBlank @Email String email,
        @NotBlank @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,}$") String password,
        @Size(min = 2, max = 12) @Pattern(regexp = ".*\\S.*") String nickname) {} // 비우면 가입 뒤 PATCH /users/me로 받는다
    public record LoginRequest(@NotBlank String email, @NotBlank String password) {}
    public record TokenRequest(@NotBlank String refreshToken) {}

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AuthService.Signed> signup(@Valid @RequestBody SignupRequest r) {
        return ApiResponse.ok(auth.signup(r.email(), r.password(), r.nickname()));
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
