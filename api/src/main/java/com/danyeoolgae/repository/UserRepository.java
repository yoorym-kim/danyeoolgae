package com.danyeoolgae.repository;

import com.danyeoolgae.entity.User;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmail(String email);
    Optional<User> findByKakaoId(Long kakaoId);
    boolean existsByIdAndDeletedAtIsNull(Long id);
    boolean existsByEmail(String email);
}
