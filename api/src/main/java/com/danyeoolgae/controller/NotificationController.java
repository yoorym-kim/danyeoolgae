package com.danyeoolgae.controller;

import com.danyeoolgae.entity.Notification;
import com.danyeoolgae.repository.NotificationRepository;

import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.global.response.ApiResponse;
import com.danyeoolgae.service.CurrentHousehold;
import com.danyeoolgae.repository.PetRepository;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** N008 알림 목록·읽음, N001 반려동물별 이탈 알림 목록. */
@RestController
@RequestMapping("/api/v1")
public class NotificationController {
    private final NotificationRepository repo;
    private final PetRepository pets;
    private final CurrentHousehold household;

    public NotificationController(NotificationRepository repo, PetRepository pets, CurrentHousehold household) {
        this.repo = repo;
        this.pets = pets;
        this.household = household;
    }

    private static Boolean readFilter(String status) {
        if (status == null) return null;
        return switch (status) {
            case "UNREAD" -> false;
            case "READ" -> true;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "status는 UNREAD 또는 READ입니다.");
        };
    }

    private static PageRequest page(int page, int size) {
        return PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100));
    }

    @GetMapping("/users/me/notifications")
    public ApiResponse<Map<String, Object>> list(@AuthenticationPrincipal Long userId,
                                                 @RequestParam(required = false) String type,
                                                 @RequestParam(required = false) String status,
                                                 @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "20") int size) {
        Page<Notification> p = repo.search(userId, type, readFilter(status), page(page, size));
        return ApiResponse.ok(Map.of("items", p.getContent().stream().map(this::item).toList(),
            "page", p.getNumber(), "totalElements", p.getTotalElements()));
    }

    @PutMapping("/users/me/notifications/{id}/read")
    @Transactional
    public ApiResponse<Void> read(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        repo.findByIdAndUserId(id, userId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "알림을 찾을 수 없습니다.")).markRead();
        return ApiResponse.ok(null);
    }

    @GetMapping("/pets/{petId}/alerts")
    public ApiResponse<Map<String, Object>> alerts(@AuthenticationPrincipal Long userId, @PathVariable Long petId,
                                                   @RequestParam(required = false) String status,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        pets.findByIdAndHouseholdId(petId, household.idOf(userId))
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PET_NOT_FOUND", "반려동물을 찾을 수 없습니다."));
        Page<Notification> p = repo.deviationsOfPet(userId, petId, readFilter(status), page(page, size));
        List<Map<String, Object>> items = p.getContent().stream().map(n -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("alertId", n.getId());
            m.put("reason", "BASELINE_DEVIATION");
            m.put("metric", n.getMetric());
            m.put("zScore", n.getZScore());
            m.put("sessionId", n.getSessionId());
            m.put("createdAt", n.getCreatedAt());
            return m;
        }).toList();
        return ApiResponse.ok(Map.of("items", items, "page", p.getNumber(), "totalElements", p.getTotalElements()));
    }

    private Map<String, Object> item(Notification n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("notificationId", n.getId());
        m.put("type", n.getType());
        m.put("sessionId", n.getSessionId());
        m.put("createdAt", n.getCreatedAt());
        m.put("read", n.isRead());
        return m;
    }
}
