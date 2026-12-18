package com.sisa.domain.community.dto.response;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** DB の UTC 時刻(LocalDateTime)を、末尾に Z が付く Instant に変える。 */
final class ResponseTimes {

  private ResponseTimes() {}

  static Instant toUtc(LocalDateTime time) {
    return time == null ? null : time.toInstant(ZoneOffset.UTC);
  }
}
