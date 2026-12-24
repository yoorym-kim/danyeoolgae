package com.danyeoolgae.controller;

import com.danyeoolgae.entity.User;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.UserRepository;
import com.danyeoolgae.service.AuthService;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.DataCleanup;
import com.danyeoolgae.service.EmailCodes;
import com.danyeoolgae.service.FeedbackService;
import com.danyeoolgae.service.HouseholdService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** M001 내 프로필과 처음 입력 단계의 완료 여부. */
@RestController
@RequestMapping("/api/v1/users/me")
public class UserController {
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final UserRepository users;
    private final PetRepository pets;
    private final CurrentHousehold household;
    private final AuthService auth;
    private final DataCleanup cleanup;
    private final HouseholdService households;
    private final FeedbackService feedback;

    public UserController(UserRepository users, PetRepository pets, CurrentHousehold household, AuthService auth, DataCleanup cleanup,
                          HouseholdService households, FeedbackService feedback) {
        this.households = households;
        this.feedback = feedback;
        this.users = users;
        this.pets = pets;
        this.household = household;
        this.auth = auth;
        this.cleanup = cleanup;
    }

    public record Me(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long userId,
                     @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "아직 정하지 않았으면 null") String nickname,
                     @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "반려동물을 한 번이라도 등록했고 닉네임도 정했다") boolean onboarded,
                     @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "카카오로 가입했으면 false") boolean hasPassword,
                     @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "카카오가 이메일을 주지 않았으면 null") String email,
                     @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"EMAIL", "KAKAO"}, description = "가입하고 로그인하는 방법") String loginType) {}
    public record UpdateMe(@NotBlank String nickname) {}
    public record PasswordCode(@NotBlank String code) {}
    public record ChangePassword(@NotBlank @Pattern(regexp = AuthController.PASSWORD) String password,
                                 @NotBlank @Schema(description = "메일로 받은 코드") String emailCode) {}
    public record SendFeedback(@NotBlank @Size(max = FeedbackService.MAX_LENGTH) String content) {}
    public record Withdraw(@Schema(nullable = true, description = "hasPassword가 false면 비운다") String password) {}

    /** 꺼도 이미 받은 알림은 남고, 분석 결과와 리포트는 그대로 볼 수 있다. */
    public record NotificationSettings(@NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "분석 완료·실패") Boolean analysis,
                                       @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "평소와 다른 기록") Boolean deviation,
                                       @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "매일 20시의 하루 요약") boolean digest,
                                       @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "푸시를 보내지 않는 시간의 시작 HH:mm(한국 시각). 정하지 않았으면 null") String quietStart,
                                       @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "끝 HH:mm. 시작보다 이르면 다음 날이다") String quietEnd) {
        static NotificationSettings of(User u) {
            return new NotificationSettings(u.isNotifyAnalysis(), u.isNotifyDeviation(), u.isNotifyDigest(), text(u.getQuietStart()), text(u.getQuietEnd()));
        }
        private static String text(LocalTime t) { return t == null ? null : HH_MM.format(t); }
    }

    /** 새 값을 빼고 보내는 옛 화면이 설정을 지우지 않도록, 빠진 필드와 null을 구분한다. */
    public static class UpdateNotificationSettings {
        @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "분석 완료·실패") public Boolean analysis;
        @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "평소와 다른 기록") public Boolean deviation;
        @Schema(description = "매일 20시의 하루 요약. 빼면 지금 값을 유지한다") public Boolean digest;
        @Schema(nullable = true, description = "HH:mm(한국 시각). quietEnd와 함께 정하거나 함께 null로 끈다. 빼면 지금 값을 유지한다") private String quietStart;
        @Schema(nullable = true, description = "HH:mm. quietStart보다 이르면 다음 날이다. 빼면 지금 값을 유지한다") private String quietEnd;
        private boolean hasStart, hasEnd;

        public String getQuietStart() { return quietStart; }
        public String getQuietEnd() { return quietEnd; }
        public void setQuietStart(String v) { quietStart = v; hasStart = true; }
        public void setQuietEnd(String v) { quietEnd = v; hasEnd = true; }
    }

    /** N005 받을 알림 종류. */
    @GetMapping("/notification-settings")
    public ApiResponse<NotificationSettings> notificationSettings(@AuthenticationPrincipal Long userId) {
        User u = find(userId);
        return ApiResponse.ok(NotificationSettings.of(u));
    }

    @PutMapping("/notification-settings")
    @Transactional
    public ApiResponse<NotificationSettings> updateNotificationSettings(@AuthenticationPrincipal Long userId, @Valid @RequestBody UpdateNotificationSettings r) {
        User u = find(userId);
        LocalTime start = r.hasStart ? time(r.quietStart) : u.getQuietStart(), end = r.hasEnd ? time(r.quietEnd) : u.getQuietEnd();
        if ((start == null) != (end == null) || (start != null && start.equals(end))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "조용한 시간은 시작과 끝을 서로 다르게 함께 정해 주세요.");
        }
        u.setNotifications(r.analysis, r.deviation, r.digest == null ? u.isNotifyDigest() : r.digest);
        u.setQuiet(start, end);
        return ApiResponse.ok(NotificationSettings.of(u));
    }

    private static LocalTime time(String hhmm) {
        if (hhmm == null) return null;
        if (!hhmm.matches("([01]\\d|2[0-3]):[0-5]\\d")) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "시각은 HH:mm으로 적어 주세요.");
        return LocalTime.parse(hhmm);
    }

    @GetMapping
    public ApiResponse<Me> me(@AuthenticationPrincipal Long userId) {
        return ApiResponse.ok(toMe(find(userId)));
    }

    @PatchMapping
    @Transactional
    public ApiResponse<Me> update(@AuthenticationPrincipal Long userId, @Valid @RequestBody UpdateMe r) {
        String nickname = r.nickname().strip();
        if (nickname.length() < 2 || nickname.length() > 12) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "닉네임은 2~12자로 입력해 주세요.");
        }
        User u = find(userId);
        households.rename(u, nickname);
        return ApiResponse.ok(toMe(u));
    }

    /** M001 비밀번호를 바꾸기 전에 가입한 이메일로 인증코드를 보낸다. */
    @PostMapping("/password/email-code")
    public ApiResponse<EmailCodes.Sent> sendPasswordCode(@AuthenticationPrincipal Long userId) {
        return ApiResponse.ok(auth.sendPasswordCode(userId));
    }

    @PostMapping("/password/email-code/verify")
    public ApiResponse<EmailCodes.Verified> verifyPasswordCode(@AuthenticationPrincipal Long userId, @Valid @RequestBody PasswordCode r) {
        return ApiResponse.ok(auth.verifyPasswordCode(userId, r.code()));
    }

    /** 다른 기기는 모두 로그아웃되고, 이 기기는 돌려준 토큰으로 계속 쓴다. */
    @PutMapping("/password")
    public ApiResponse<AuthService.Tokens> changePassword(@AuthenticationPrincipal Long userId, @Valid @RequestBody ChangePassword r) {
        return ApiResponse.ok(auth.changePassword(userId, r.password(), r.emailCode()));
    }

    /** 개발자에게 한 마디. 보낸 사람과 함께 저장한다. */
    @PostMapping("/feedback")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Void> sendFeedback(@AuthenticationPrincipal Long userId, @Valid @RequestBody SendFeedback r) {
        feedback.save(userId, r.content().strip());
        return ApiResponse.ok(null);
    }

    /** M003 영상·캡처·사진은 바로, 계정 정보는 30일 뒤에 지운다. 함께하는 사람이 있으면 기록과 파일은 남는다. 파일을 못 지워도 탈퇴는 끝나며 정리 작업이 다시 지운다. */
    @DeleteMapping
    public ApiResponse<Void> withdraw(@AuthenticationPrincipal Long userId, @Valid @RequestBody Withdraw r) {
        Long closed = auth.withdraw(userId, r.password());
        if (closed != null) cleanup.deleteHouseholdFiles(closed);
        return ApiResponse.ok(null);
    }

    /** 삭제한 아이도 센다. 다 지운 사용자를 처음 화면으로 돌려보내지 않는다. */
    private Me toMe(User u) {
        return new Me(u.getId(), u.getNickname(), u.getNickname() != null && pets.existsByHouseholdId(household.idOf(u.getId())), u.getPasswordHash() != null,
            u.getEmail(), u.isKakao() ? "KAKAO" : "EMAIL");
    }

    private User find(Long userId) {
        return users.findById(userId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "사용자를 찾을 수 없습니다."));
    }
}
