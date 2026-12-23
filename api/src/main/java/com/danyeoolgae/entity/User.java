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
    private LocalDateTime createdAt;
    private LocalDateTime deletedAt;

    protected User() {}

    public User(String email, String passwordHash, String nickname) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.nickname = nickname;
        this.createdAt = LocalDateTime.now();
    }

    /** 카카오로 가입한 사용자. 이메일과 비밀번호가 없다. */
    public static User ofKakao(long kakaoId) {
        User u = new User(null, null, null);
        u.kakaoId = kakaoId;
        return u;
    }

    public boolean isDeleted() { return deletedAt != null; }
    public void delete(LocalDateTime now) { this.deletedAt = now; }
    public Long getId() { return id; }
    /** 카카오로 가입했으면 null. */
    public String getEmail() { return email; }
    /** 카카오로 가입했으면 null. */
    public String getPasswordHash() { return passwordHash; }
    /** 가입 직후에는 null. */
    public String getNickname() { return nickname; }
    public void setNickname(String nickname) { this.nickname = nickname; }
}
