package com.danyeoolgae.service;

import com.danyeoolgae.entity.Household;
import com.danyeoolgae.entity.HouseholdInvite;
import com.danyeoolgae.entity.HouseholdMember;
import com.danyeoolgae.entity.User;
import com.danyeoolgae.global.exception.ApiException;
import com.danyeoolgae.repository.HouseholdInviteRepository;
import com.danyeoolgae.repository.HouseholdMemberRepository;
import com.danyeoolgae.repository.HouseholdRepository;
import com.danyeoolgae.repository.NotificationRepository;
import com.danyeoolgae.repository.PetRepository;
import com.danyeoolgae.repository.SceneRepository;
import com.danyeoolgae.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F001~F003 가구와 구성원. 한 사람은 가구 하나에만 속하고, 가구에는 소유자가 한 명 이상 있다.
 * 구성원을 바꾸는 일은 가구 행을 잠그고 해서, 두 소유자가 서로를 동시에 내려도 소유자가 남는다.
 */
@Service
public class HouseholdService {
    private final HouseholdRepository households;
    private final HouseholdMemberRepository members;
    private final HouseholdInviteRepository invites;
    private final UserRepository users;
    private final PetRepository pets;
    private final SceneRepository scenes;
    private final NotificationRepository notifications;
    private final ApplicationEventPublisher events;
    private final PushService pushes;
    private final SecureRandom random = new SecureRandom();

    public HouseholdService(HouseholdRepository households, HouseholdMemberRepository members, HouseholdInviteRepository invites,
                            UserRepository users, PetRepository pets, SceneRepository scenes, NotificationRepository notifications,
                            ApplicationEventPublisher events, PushService pushes) {
        this.pushes = pushes;
        this.households = households;
        this.members = members;
        this.invites = invites;
        this.users = users;
        this.pets = pets;
        this.scenes = scenes;
        this.notifications = notifications;
        this.events = events;
    }

    /** expiresAt은 UTC. token은 이때 한 번만 볼 수 있다. */
    public record Issued(String token, LocalDateTime expiresAt) {}
    /** inviter는 닉네임을 정하지 않았으면 null. */
    public record Preview(String inviter, LocalDateTime expiresAt) {}

    /** 참여할 수 없는 이유. 참여하기를 누르기 전에도 같은 말로 알린다. */
    public record Blocked(String code, String message) {}

    private Household create(User u) {
        return households.save(new Household(u.getNickname() == null ? "우리집" : u.getNickname() + "네"));
    }

    /** 가입한 사람의 가구를 만든다. */
    public Long open(User u) {
        Household h = create(u);
        members.save(new HouseholdMember(h.getId(), u.getId(), HouseholdMember.OWNER));
        return h.getId();
    }

    /** 새 링크를 만들면 앞서 만든 링크는 쓸 수 없다. 잘못 보냈을 때 새로 만들면 된다. */
    @Transactional
    public Issued invite(Long userId, Long householdId, int hours) {
        requireOwner(lock(userId, householdId), userId);
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        invites.deleteByHouseholdId(householdId);
        HouseholdInvite i = invites.save(new HouseholdInvite(householdId, userId, hash(token), utcNow().plusHours(hours)));
        return new Issued(token, i.getExpiresAt());
    }

    public Preview preview(String token) {
        HouseholdInvite i = valid(token);
        return new Preview(users.findById(i.getCreatedBy()).map(User::getNickname).orElse(null), i.getExpiresAt());
    }

    /** 지금 이 초대로 참여할 수 없으면 그 이유, 참여할 수 있으면 null. */
    @Transactional(readOnly = true)
    public Blocked check(Long userId, String token) {
        HouseholdInvite i = valid(token);
        return blocked(userId, memberOf(userId).getHouseholdId(), i);
    }

    private Blocked blocked(Long userId, Long mine, HouseholdInvite i) {
        if (mine.equals(i.getHouseholdId())) {
            return userId.equals(i.getCreatedBy())
                ? new Blocked("OWN_INVITE", "내가 만든 초대 링크입니다. 함께 키우는 분에게 보내 주세요.")
                : new Blocked("ALREADY_MEMBER", "이미 이 집에서 함께하고 있습니다.");
        }
        List<HouseholdMember> now = members.findByHouseholdId(mine);
        if (now.size() != 1 || !now.get(0).getUserId().equals(userId)) {
            return new Blocked("HOUSEHOLD_IN_USE", "이미 다른 집에서 함께하고 있습니다. 그 집에서 나온 뒤 참여해 주세요.");
        }
        if (pets.existsByHouseholdId(mine) || scenes.existsByHouseholdId(mine)) {
            return new Blocked("HOUSEHOLD_IN_USE", "이미 등록한 아이나 장소가 있어 참여할 수 없습니다. 두 집의 기록이 섞이지 않도록 새 계정으로 참여해 주세요.");
        }
        String nickname = users.findById(userId).orElseThrow().getNickname();
        if (taken(i.getHouseholdId(), userId, nickname)) {
            return new Blocked("NICKNAME_DUPLICATED", "이 집에 '" + nickname + "' 별명을 쓰는 분이 이미 있습니다. 별명을 바꾼 뒤 참여해 주세요.");
        }
        return null;
    }

    /** M001 F002 같은 집에서는 별명이 겹치지 않는다. 동시에 바꿔도 겹치지 않도록 가구를 잠그고 확인한다. */
    @Transactional
    public void rename(User u, String nickname) {
        Long mine = memberOf(u.getId()).getHouseholdId();
        households.lock(mine);
        if (!nickname.equals(u.getNickname()) && taken(mine, u.getId(), nickname)) {
            throw new ApiException(HttpStatus.CONFLICT, "NICKNAME_DUPLICATED", "우리집에서 이미 쓰고 있는 별명입니다. 다른 별명을 정해 주세요.");
        }
        u.setNickname(nickname);
    }

    private boolean taken(Long householdId, Long userId, String nickname) {
        if (nickname == null) return false;
        List<Long> others = members.findByHouseholdId(householdId).stream().map(HouseholdMember::getUserId).filter(id -> !id.equals(userId)).toList();
        return users.findAllById(others).stream().anyMatch(o -> nickname.equalsIgnoreCase(o.getNickname()));
    }

    /** 아직 아무것도 등록하지 않은 사람만 옮긴다. 쓰던 가구가 있으면 그 기록을 볼 사람이 없어지기 때문이다. */
    @Transactional
    public Long accept(Long userId, String token) {
        HouseholdInvite i = valid(token);
        Long mine = memberOf(userId).getHouseholdId();
        // 서로 초대해도 멈추지 않게 항상 번호가 작은 가구부터 잠근다
        Stream.of(mine, i.getHouseholdId()).sorted().forEach(households::lock);
        Blocked b = blocked(userId, mine, i); // 잠근 뒤에 확인한다
        if (b != null) throw new ApiException(HttpStatus.CONFLICT, b.code(), b.message());
        if (invites.use(i.getId()) == 0) throw notFound();
        invites.deleteByHouseholdId(mine);
        households.findById(mine).orElseThrow().delete(LocalDateTime.now());
        memberOf(userId).moveTo(i.getHouseholdId(), HouseholdMember.MEMBER);
        changed(userId);
        return i.getHouseholdId();
    }

    @Transactional
    public void changeRole(Long userId, Long householdId, Long targetId, String role) {
        List<HouseholdMember> all = lock(userId, householdId);
        requireOwner(all, userId);
        HouseholdMember target = in(all, targetId);
        if (!HouseholdMember.OWNER.equals(role)) requireAnotherOwner(all, target);
        target.setRole(role);
        if (!target.isOwner()) invites.deleteByHouseholdId(householdId);
    }

    /** 소유자가 내보내거나 스스로 나간다. 기록은 가구에 남고, 나간 사람은 빈 가구에서 새로 시작한다. */
    @Transactional
    public void remove(Long userId, Long householdId, Long targetId) {
        List<HouseholdMember> all = lock(userId, householdId);
        if (!userId.equals(targetId)) requireOwner(all, userId);
        HouseholdMember target = in(all, targetId);
        requireAnotherOwner(all, target);
        forget(target);
        target.moveTo(create(users.findById(targetId).orElseThrow()).getId(), HouseholdMember.OWNER);
        changed(targetId);
    }

    /** 탈퇴. 혼자 쓰던 가구면 가구도 닫고 그 번호를, 다른 사람이 남아 있으면 자리만 비우고 null을 돌려준다. */
    @Transactional
    public Long withdraw(Long userId, LocalDateTime now) {
        Long householdId = memberOf(userId).getHouseholdId();
        List<HouseholdMember> all = lock(userId, householdId);
        HouseholdMember me = in(all, userId);
        changed(userId);
        pushes.forget(userId);
        if (all.size() == 1) {
            invites.deleteByHouseholdId(householdId);
            households.findById(householdId).orElseThrow().delete(now);
            return householdId;
        }
        requireAnotherOwner(all, me);
        forget(me);
        members.delete(me);
        return null;
    }

    /** 볼 수 없게 된 기록의 알림과, 그 사람이 만들었을 수 있는 초대 링크를 지운다. */
    private void forget(HouseholdMember m) {
        pushes.cancel(m.getUserId());
        notifications.deleteByUserId(m.getUserId());
        invites.deleteByHouseholdId(m.getHouseholdId());
    }

    private void changed(Long userId) { events.publishEvent(new EventStream.HouseholdChanged(userId)); }

    /** 내 가구가 아니면 있는지도 알리지 않는다. */
    private List<HouseholdMember> lock(Long userId, Long householdId) {
        households.lock(householdId).orElseThrow(HouseholdService::noHousehold);
        List<HouseholdMember> all = members.findByHouseholdId(householdId);
        if (all.stream().noneMatch(m -> m.getUserId().equals(userId))) throw noHousehold();
        return all;
    }

    private static HouseholdMember in(List<HouseholdMember> all, Long userId) {
        return all.stream().filter(m -> m.getUserId().equals(userId)).findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "구성원을 찾을 수 없습니다."));
    }

    private static void requireOwner(List<HouseholdMember> all, Long userId) {
        if (!in(all, userId).isOwner()) throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "가구 소유자만 할 수 있습니다.");
    }

    private static void requireAnotherOwner(List<HouseholdMember> all, HouseholdMember target) {
        if (all.stream().noneMatch(m -> m.isOwner() && !Objects.equals(m.getUserId(), target.getUserId()))) {
            throw new ApiException(HttpStatus.CONFLICT, "LAST_OWNER", "소유자가 한 명은 있어야 합니다. 함께하는 분을 먼저 소유자로 바꿔 주세요.");
        }
    }

    private HouseholdMember memberOf(Long userId) {
        return members.findByUserId(userId).orElseThrow(HouseholdService::noHousehold);
    }

    private HouseholdInvite valid(String token) {
        HouseholdInvite i = invites.findByTokenHash(hash(token)).orElseThrow(HouseholdService::notFound);
        if (!i.getExpiresAt().isAfter(utcNow())) throw new ApiException(HttpStatus.GONE, "INVITE_EXPIRED", "만료된 초대입니다. 새 링크를 받아 주세요.");
        return i;
    }

    private static LocalDateTime utcNow() { return LocalDateTime.now(ZoneOffset.UTC); }
    private static ApiException noHousehold() { return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "가구를 찾을 수 없습니다."); }
    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "INVITE_NOT_FOUND", "이미 사용했거나 새 링크로 바뀐 초대입니다. 새 링크를 받아 주세요.");
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
