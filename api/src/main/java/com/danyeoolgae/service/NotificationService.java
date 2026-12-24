package com.danyeoolgae.service;

import com.danyeoolgae.config.TimeConfig;
import com.danyeoolgae.entity.Notification;
import com.danyeoolgae.repository.NotificationRepository;

import com.danyeoolgae.entity.HouseholdMember;
import com.danyeoolgae.entity.User;
import com.danyeoolgae.repository.HouseholdMemberRepository;
import com.danyeoolgae.repository.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/** 서비스 내 알림. 가구의 구성원 중 그 종류를 켜 둔 사람에게 하나씩 만든다. 푸시 채널은 후속 단계. */
@Service
public class NotificationService {
    /** 같은 반려동물의 이탈 알림 사이 최소 간격(제안값). 운영에서는 Redis TTL로 옮길 수 있다. */
    static final Duration DEVIATION_COOLDOWN = Duration.ofHours(6);

    private final NotificationRepository repo;
    private final HouseholdMemberRepository members;
    private final UserRepository users;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    public NotificationService(NotificationRepository repo, HouseholdMemberRepository members, UserRepository users, Clock clock,
                               ApplicationEventPublisher events) {
        this.events = events;
        this.repo = repo;
        this.members = members;
        this.users = users;
        this.clock = clock;
    }

    /** 알림 시각과 쿨다운 비교가 같은 기준(한국 시각)을 쓰도록 여기서만 만든다. */
    private LocalDateTime now() { return LocalDateTime.now(clock.withZone(TimeConfig.KOREA)); }

    /** 분석 완료·실패는 학습 기간과 무관하게 보낸다. */
    public void analysisFinished(Long householdId, Long sessionId, Long petId, boolean ok) {
        fanOut(householdId, ok ? "ANALYSIS_DONE" : "ANALYSIS_FAILED", sessionId, petId, null, null);
    }

    /** 기준선 이탈 알림. 같은 세션·반려동물은 한 번만, 쿨다운 안에 같은 반려동물에게 이미 보냈어도 보내지 않는다. */
    public boolean baselineDeviation(Long householdId, Long sessionId, Long petId, String metric, double z) {
        if (sessionId != null && repo.existsBySessionIdAndPetIdAndType(sessionId, petId, "BASELINE_DEVIATION")) return false;
        if (repo.existsByHouseholdIdAndPetIdAndTypeAndCreatedAtAfter(householdId, petId, "BASELINE_DEVIATION",
            now().minus(DEVIATION_COOLDOWN))) {
            return false;
        }
        fanOut(householdId, "BASELINE_DEVIATION", sessionId, petId, metric, z);
        return true;
    }

    private void fanOut(Long householdId, String type, Long sessionId, Long petId, String metric, Double z) {
        LocalDateTime createdAt = now();
        var ids = members.findByHouseholdId(householdId).stream().map(HouseholdMember::getUserId).toList();
        for (User u : users.findAllById(ids)) {
            if (!(type.equals("BASELINE_DEVIATION") ? u.isNotifyDeviation() : u.isNotifyAnalysis())) continue;
            repo.save(new Notification(u.getId(), householdId, type, sessionId, petId, metric, z, createdAt));
            events.publishEvent(new EventStream.AlertCreated(u.getId(), type, sessionId));
        }
    }
}
