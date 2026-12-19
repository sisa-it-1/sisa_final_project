package com.sisa.domain.notification.repository;

import com.sisa.domain.notification.entity.Notification;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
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

  /**
   * 通知を原子的に登録する。
   *
   * <p>同一イベントの通知が既に存在する場合は、既存の内容及び既読状態を維持する。
   */
  @Modifying(flushAutomatically = true, clearAutomatically = false)
  @Query(
      value =
          """
          INSERT INTO notifications (
              tenant_id,
              recipient_user_id,
              assignment_id,
              report_id,
              event_type,
              event_key,
              message,
              read_at,
              created_at,
              updated_at
          )
          VALUES (
              :tenantId,
              :recipientUserId,
              :assignmentId,
              :reportId,
              :eventType,
              :eventKey,
              :message,
              NULL,
              UTC_TIMESTAMP(6),
              UTC_TIMESTAMP(6)
          )
          ON DUPLICATE KEY UPDATE id = id
          """,
      nativeQuery = true)
  void insertIfAbsent(
      @Param("tenantId") Long tenantId,
      @Param("recipientUserId") Long recipientUserId,
      @Param("assignmentId") Long assignmentId,
      @Param("reportId") Long reportId,
      @Param("eventType") String eventType,
      @Param("eventKey") String eventKey,
      @Param("message") String message);

  /** 読み取り状態の更新時に対象通知を排他ロックする。 呼び出し元のトランザクション内で使用する。 */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Notification> findForUpdateByTenantIdAndRecipientUserIdAndId(
      Long tenantId, Long recipientUserId, Long id);
}
