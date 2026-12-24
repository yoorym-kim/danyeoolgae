package com.danyeoolgae.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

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
    /** 가입 직후에는 null. */
    public String getNickname() { return nickname; }
    /** N005 분석 완료·실패 알림을 받는지. */
    public boolean isNotifyAnalysis() { return notifyAnalysis; }
    /** N005 평소와 다른 기록 알림을 받는지. */
    public boolean isNotifyDeviation() { return notifyDeviation; }
    public void setNotifications(boolean analysis, boolean deviation) { this.notifyAnalysis = analysis; this.notifyDeviation = deviation; }
    public void setNickname(String nickname) { this.nickname = nickname; }
}
