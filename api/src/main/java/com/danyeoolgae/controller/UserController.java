package com.danyeoolgae.controller;

import com.danyeoolgae.entity.User;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.UserRepository;
import com.danyeoolgae.service.CurrentHousehold;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** M001 내 프로필과 처음 입력 단계의 완료 여부. */
@RestController
@RequestMapping("/api/v1/users/me")
public class UserController {
    private final UserRepository users;
    private final PetRepository pets;
    private final CurrentHousehold household;

    public UserController(UserRepository users, PetRepository pets, CurrentHousehold household) {
        this.users = users;
        this.pets = pets;
        this.household = household;
    }

    public record Me(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long userId,
                     @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "아직 정하지 않았으면 null") String nickname,
                     @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "반려견을 한 번이라도 등록했고 닉네임도 정했다") boolean onboarded) {}
    public record UpdateMe(@NotBlank String nickname) {}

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
        u.setNickname(nickname);
        return ApiResponse.ok(toMe(u));
    }

    /** 삭제한 아이도 센다. 다 지운 사용자를 처음 화면으로 돌려보내지 않는다. */
    private Me toMe(User u) {
        return new Me(u.getId(), u.getNickname(), u.getNickname() != null && pets.existsByHouseholdId(household.idOf(u.getId())));
    }

    private User find(Long userId) {
        return users.findById(userId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "사용자를 찾을 수 없습니다."));
    }
}
