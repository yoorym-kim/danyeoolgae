package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Household;
import com.danyeoolgae.entity.User;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.repository.HouseholdMemberRepository;
import com.danyeoolgae.repository.HouseholdRepository;
import com.danyeoolgae.repository.UserRepository;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.service.HouseholdService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** F001 가구, F002 초대, F003 구성원 권한. */
@RestController
@RequestMapping("/api/v1")
public class HouseholdController {
    static final int DEFAULT_HOURS = 72;

    private final HouseholdRepository households;
    private final HouseholdMemberRepository members;
    private final UserRepository users;
    private final HouseholdService service;
    private final CurrentHousehold current;
    private final String publicUrl;

    public HouseholdController(HouseholdRepository households, HouseholdMemberRepository members, UserRepository users,
                               HouseholdService service, CurrentHousehold current, @Value("${app.public-url}") String publicUrl) {
        this.households = households;
        this.members = members;
        this.users = users;
        this.service = service;
        this.current = current;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    public record MemberDto(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long userId,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "아직 정하지 않았으면 null") String nickname,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"OWNER", "MEMBER"}) String role) {}
    public record HouseholdDto(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long householdId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
                               @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<MemberDto> members) {}
    public record CreateInvite(@Schema(description = "비우면 72시간") @Min(1) @Max(168) Integer expiresInHours) {}
    public record InviteCreated(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String inviteUrl,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "만료 시각. UTC 기준, 시간대 없음") LocalDateTime expiresAt) {}
    public record InvitePreview(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "초대한 사람의 닉네임") String inviter,
                                @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "만료 시각. UTC 기준, 시간대 없음") LocalDateTime expiresAt) {}
    public record InviteCheck(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "참여할 수 없는 이유. 참여할 수 있으면 null",
                                  allowableValues = {"OWN_INVITE", "ALREADY_MEMBER", "HOUSEHOLD_IN_USE", "NICKNAME_DUPLICATED"}) String blocked,
                              @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "사용자에게 보여 줄 이유") String reason) {}
    public record Joined(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long householdId,
                         @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"MEMBER"}) String role) {}
    public record ChangeRole(@NotNull @Schema(allowableValues = {"OWNER", "MEMBER"}) @Pattern(regexp = "OWNER|MEMBER") String role) {}

    @GetMapping("/households/me")
    public ApiResponse<HouseholdDto> me(@AuthenticationPrincipal Long userId) {
        return ApiResponse.ok(household(current.idOf(userId)));
    }

    @PostMapping("/households/{id}/invites")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<InviteCreated> invite(@AuthenticationPrincipal Long userId, @PathVariable Long id, @Valid @RequestBody CreateInvite r) {
        HouseholdService.Issued i = service.invite(userId, id, r.expiresInHours() == null ? DEFAULT_HOURS : r.expiresInHours());
        return ApiResponse.ok(new InviteCreated(publicUrl + "/invite/" + i.token(), i.expiresAt()));
    }

    /** 로그인하지 않아도 볼 수 있다. 구성원과 아이 정보는 주지 않는다. */
    @GetMapping("/invites/{token}")
    public ApiResponse<InvitePreview> preview(@PathVariable String token) {
        HouseholdService.Preview p = service.preview(token);
        return ApiResponse.ok(new InvitePreview(p.inviter(), p.expiresAt()));
    }

    /** 로그인한 사람이 참여하기를 누르기 전에, 참여할 수 있는지 미리 알린다. */
    @GetMapping("/invites/{token}/check")
    public ApiResponse<InviteCheck> check(@AuthenticationPrincipal Long userId, @PathVariable String token) {
        HouseholdService.Blocked b = service.check(userId, token);
        return ApiResponse.ok(b == null ? new InviteCheck(null, null) : new InviteCheck(b.code(), b.message()));
    }

    @PostMapping("/invites/{token}/accept")
    public ApiResponse<Joined> accept(@AuthenticationPrincipal Long userId, @PathVariable String token) {
        return ApiResponse.ok(new Joined(service.accept(userId, token), "MEMBER"));
    }

    @PatchMapping("/households/{id}/members/{memberId}")
    public ApiResponse<HouseholdDto> changeRole(@AuthenticationPrincipal Long userId, @PathVariable Long id, @PathVariable Long memberId,
                                                @Valid @RequestBody ChangeRole r) {
        service.changeRole(userId, id, memberId, r.role());
        return ApiResponse.ok(household(id));
    }

    /** 소유자는 다른 구성원을 내보내고, 누구나 스스로 나갈 수 있다. */
    @DeleteMapping("/households/{id}/members/{memberId}")
    public ApiResponse<Void> remove(@AuthenticationPrincipal Long userId, @PathVariable Long id, @PathVariable Long memberId) {
        service.remove(userId, id, memberId);
        return ApiResponse.ok(null);
    }

    private HouseholdDto household(Long id) {
        Household h = households.findById(id).orElseThrow();
        List<MemberDto> list = members.findByHouseholdId(id).stream().map(m -> {
            User u = users.findById(m.getUserId()).orElseThrow();
            return new MemberDto(u.getId(), u.getNickname(), m.getRole());
        }).toList();
        return new HouseholdDto(h.getId(), h.getName(), list);
    }
}
