package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.time.LocalTime;

@Entity
@Table(name = "users")
public class User {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String email;
    private String passwordHash;
    private Long kakaoId;
    private String nickname;
    private boolean notifyAnalysis = true;
    private boolean notifyDeviation = true;
    private boolean notifyDigest = false;
    private LocalTime quietStart;
    private LocalTime quietEnd;
    private LocalDateTime termsAgreedAt;
    private LocalDateTime createdAt;
    private LocalDateTime deletedAt;

    protected User() {}

    public User(String email, String passwordHash, String nickname) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.nickname = nickname;
        this.createdAt = LocalDateTime.now();
    }

    /** 카카오로 가입한 사용자. 비밀번호가 없고, 카카오가 이메일을 주지 않으면 이메일도 없다. */
    public static User ofKakao(long kakaoId, String email) {
        User u = new User(email, null, null);
        u.kakaoId = kakaoId;
        return u;
    }

    public boolean isDeleted() { return deletedAt != null; }
    public void delete(LocalDateTime now) { this.deletedAt = now; }
    public Long getId() { return id; }
    /** 카카오로 가입했는데 카카오가 이메일을 주지 않았으면 null. */
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public boolean isKakao() { return kakaoId != null; }
    public void agreeTerms(LocalDateTime now) { this.termsAgreedAt = now; }
    public LocalDateTime getTermsAgreedAt() { return termsAgreedAt; }
    /** 카카오로 가입했으면 null. */
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String hash) { this.passwordHash = hash; }
    /** 가입 직후에는 null. */
    public String getNickname() { return nickname; }
    /** N005 분석 완료·실패 알림을 받는지. */
    public boolean isNotifyAnalysis() { return notifyAnalysis; }
    /** N005 평소와 다른 기록 알림을 받는지. */
    public boolean isNotifyDeviation() { return notifyDeviation; }
    /** N003 하루 요약을 받는지. */
    public boolean isNotifyDigest() { return notifyDigest; }
    public void setNotifications(boolean analysis, boolean deviation, boolean digest) {
        this.notifyAnalysis = analysis;
        this.notifyDeviation = deviation;
        this.notifyDigest = digest;
    }
    /** N005 푸시를 보내지 않는 시간(한국 시각). 정하지 않았으면 둘 다 null. 시작이 끝보다 늦으면 자정을 넘긴다. */
    public LocalTime getQuietStart() { return quietStart; }
    public LocalTime getQuietEnd() { return quietEnd; }
    public void setQuiet(LocalTime start, LocalTime end) { this.quietStart = start; this.quietEnd = end; }
    /** 지금 만든 알림의 푸시를 보낼 시각. 조용한 시간이면 끝나는 시각이다. */
    public LocalDateTime pushAt(LocalDateTime now) {
        if (quietStart == null) return now;
        LocalTime t = now.toLocalTime();
        boolean started = !t.isBefore(quietStart), notEnded = t.isBefore(quietEnd);
        if (quietStart.isBefore(quietEnd) ? !(started && notEnded) : !(started || notEnded)) return now;
        LocalDateTime end = now.toLocalDate().atTime(quietEnd);
        return end.isAfter(now) ? end : end.plusDays(1);
    }
    public void setNickname(String nickname) { this.nickname = nickname; }
}
