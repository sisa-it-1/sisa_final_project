package com.sisa.domain.notification.dto.response;

import java.util.List;
import org.springframework.data.domain.Page;

/** 通知一覧のページングレスポンス。 */
public record NotificationPageResponse(
    List<NotificationSummary> items, int page, int size, long totalElements, int totalPages) {

  public NotificationPageResponse {
    items = List.copyOf(items);
  }

  public static NotificationPageResponse from(Page<NotificationSummary> result) {

    return new NotificationPageResponse(
        result.getContent(),
        result.getNumber(),
        result.getSize(),
        result.getTotalElements(),
        result.getTotalPages());
  }
}
