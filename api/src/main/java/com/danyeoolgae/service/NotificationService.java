package com.danyeoolgae.service;

import com.danyeoolgae.entity.Notification;
import com.danyeoolgae.repository.NotificationRepository;

import com.danyeoolgae.entity.HouseholdMember;
import com.danyeoolgae.repository.HouseholdMemberRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;

/** 서비스 내 알림. 가구의 모든 구성원에게 하나씩 만든다. 푸시 채널은 후속 단계. */
@Service
public class NotificationService {
    /** 같은 반려동물의 이탈 알림 사이 최소 간격(제안값). 운영에서는 Redis TTL로 옮길 수 있다. */
    static final Duration DEVIATION_COOLDOWN = Duration.ofHours(6);

    private final NotificationRepository repo;
    private final HouseholdMemberRepository members;

    public NotificationService(NotificationRepository repo, HouseholdMemberRepository members) {
        this.repo = repo;
        this.members = members;
    }

    /** 분석 완료·실패는 학습 기간과 무관하게 보낸다. */
    public void analysisFinished(Long householdId, Long sessionId, Long petId, boolean ok) {
        fanOut(householdId, ok ? "ANALYSIS_DONE" : "ANALYSIS_FAILED", sessionId, petId, null, null);
    }

    /** 기준선 이탈 알림. 쿨다운 안에 같은 반려동물에게 이미 보냈다면 보내지 않는다. */
    public boolean baselineDeviation(Long householdId, Long sessionId, Long petId, String metric, double z) {
        if (repo.existsByHouseholdIdAndPetIdAndTypeAndCreatedAtAfter(householdId, petId, "BASELINE_DEVIATION",
            LocalDateTime.now().minus(DEVIATION_COOLDOWN))) {
            return false;
        }
        fanOut(householdId, "BASELINE_DEVIATION", sessionId, petId, metric, z);
        return true;
    }

    private void fanOut(Long householdId, String type, Long sessionId, Long petId, String metric, Double z) {
        for (HouseholdMember m : members.findByHouseholdId(householdId)) {
            repo.save(new Notification(m.getUserId(), householdId, type, sessionId, petId, metric, z));
        }
    }
}
