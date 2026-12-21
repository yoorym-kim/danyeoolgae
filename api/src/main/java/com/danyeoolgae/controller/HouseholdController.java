package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Household;
import com.danyeoolgae.entity.HouseholdMember;
import com.danyeoolgae.repository.HouseholdMemberRepository;
import com.danyeoolgae.repository.HouseholdRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.entity.User;
import com.danyeoolgae.repository.UserRepository;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/households")
public class HouseholdController {
    private final HouseholdRepository households;
    private final HouseholdMemberRepository members;
    private final UserRepository users;

    public HouseholdController(HouseholdRepository households, HouseholdMemberRepository members, UserRepository users) {
        this.households = households;
        this.members = members;
        this.users = users;
    }

    public record MemberDto(Long userId, String nickname, String role) {}
    public record HouseholdDto(Long householdId, String name, List<MemberDto> members) {}

    @GetMapping("/me")
    public ApiResponse<HouseholdDto> me(@AuthenticationPrincipal Long userId) {
        HouseholdMember mine = members.findByUserId(userId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "가구를 찾을 수 없습니다."));
        Household h = households.findById(mine.getHouseholdId()).orElseThrow();
        List<MemberDto> list = members.findByHouseholdId(h.getId()).stream().map(m -> {
            User u = users.findById(m.getUserId()).orElseThrow();
            return new MemberDto(u.getId(), u.getNickname(), m.getRole());
        }).toList();
        return ApiResponse.ok(new HouseholdDto(h.getId(), h.getName(), list));
    }
}
