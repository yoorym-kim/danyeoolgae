package com.danyeoolgae.repository;

import com.danyeoolgae.entity.Notification;

import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationRepository extends JpaRepository<Notification, Long> {
    Optional<Notification> findByIdAndUserId(Long id, Long userId);

    @Query("select n from Notification n where n.userId = :uid"
        + " and (:type is null or n.type = :type)"
        + " and (:read is null or n.read = :read) order by n.id desc")
    Page<Notification> search(@Param("uid") Long uid, @Param("type") String type, @Param("read") Boolean read, Pageable pageable);

    @Query("select n from Notification n where n.userId = :uid and n.petId = :petId and n.type = 'BASELINE_DEVIATION'"
        + " and (:read is null or n.read = :read) order by n.id desc")
    Page<Notification> deviationsOfPet(@Param("uid") Long uid, @Param("petId") Long petId, @Param("read") Boolean read, Pageable pageable);

    @Modifying
    @Query("update Notification n set n.read = true where n.userId = :uid and n.read = false")
    int markAllRead(@Param("uid") Long uid);

    boolean existsBySessionIdAndPetIdAndType(Long sessionId, Long petId, String type);

    boolean existsByHouseholdIdAndPetIdAndTypeAndCreatedAtAfter(Long householdId, Long petId, String type, LocalDateTime after);

    @Modifying
    @Query("delete from Notification n where n.userId = :userId")
    void deleteByUserId(@Param("userId") Long userId);
}
