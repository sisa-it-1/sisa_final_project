package com.sisa.domain.notification.controller;

import com.sisa.domain.notification.dto.response.NotificationReadResponse;
import com.sisa.domain.notification.dto.response.NotificationSummary;
import com.sisa.domain.notification.service.NotificationCommandService;
import com.sisa.domain.notification.service.NotificationQueryService;
import com.sisa.domain.report.dto.response.ReportPageResponse;
import com.sisa.global.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 알림 API를 제공하는 Controller. */
@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

  private final NotificationQueryService notificationQueryService;
  private final NotificationCommandService notificationCommandService;

  /** NTF-API-01: 현재 사용자의 알림 목록 조회. */
  @GetMapping
  public ResponseEntity<ReportPageResponse<NotificationSummary>> getNotifications(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @RequestParam(defaultValue = "false") boolean unreadOnly,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {

    ReportPageResponse<NotificationSummary> response =
        notificationQueryService.getNotifications(principal, unreadOnly, page, size);

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }

  /** NTF-API-02: 알림 읽음 처리. */
  @PatchMapping("/{notificationId}/read")
  public ResponseEntity<NotificationReadResponse> markAsRead(
      @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable Long notificationId) {

    NotificationReadResponse response =
        notificationCommandService.markAsRead(principal, notificationId);

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }
}
