package com.sisa.domain.notification.repository;

import com.sisa.domain.notification.entity.Notification;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 사용자의 알림 저장 및 조회를 담당하는 Repository. */
public interface NotificationRepository extends JpaRepository<Notification, Long> {

  @Query(
      value =
          """
      SELECT n
      FROM Notification n
      WHERE n.tenantId = :tenantId
        AND n.recipientUserId = :recipientUserId
        AND (:unreadOnly = false OR n.readAt IS NULL)
      ORDER BY n.createdAt DESC, n.id DESC
      """,
      countQuery =
          """
      SELECT COUNT(n)
      FROM Notification n
      WHERE n.tenantId = :tenantId
        AND n.recipientUserId = :recipientUserId
        AND (:unreadOnly = false OR n.readAt IS NULL)
      """)
  Page<Notification> findNotifications(
      @Param("tenantId") Long tenantId,
      @Param("recipientUserId") Long recipientUserId,
      @Param("unreadOnly") boolean unreadOnly,
      Pageable pageable);

  Optional<Notification> findByTenantIdAndRecipientUserIdAndId(
      Long tenantId, Long recipientUserId, Long id);

  boolean existsByTenantIdAndRecipientUserIdAndEventKey(
      Long tenantId, Long recipientUserId, String eventKey);
}
