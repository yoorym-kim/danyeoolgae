package com.danyeoolgae.service;

import com.danyeoolgae.repository.HouseholdMemberRepository;

import com.danyeoolgae.global.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 로그인한 사용자의 가구 ID를 찾는다. 모든 데이터는 가구 단위로 격리한다. */
@Component
public class CurrentHousehold {
    private final HouseholdMemberRepository members;

    public CurrentHousehold(HouseholdMemberRepository members) { this.members = members; }

    public Long idOf(Long userId) {
        return members.findByUserId(userId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "가구를 찾을 수 없습니다."))
            .getHouseholdId();
    }
}
