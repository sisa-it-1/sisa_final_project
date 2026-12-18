package com.sisa.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;

final class TenantContextCookieAssertions {

  private static final int MAX_AGE_SECONDS = 480;
  private static final String EXPIRES_PREFIX = "Expires=";

  private TenantContextCookieAssertions() {}

  static void assertRefreshCookie(
      String header, String expectedValue, Instant requestStarted, Instant responseReceived) {
    List<String> parts = List.of(header.split(";\\s*", -1));
    assertThat(parts.getFirst()).isEqualTo("refresh_token=" + expectedValue);
    List<String> attributes = parts.subList(1, parts.size());
    assertThat(attributes)
        .filteredOn(attribute -> attribute.startsWith(EXPIRES_PREFIX))
        .singleElement()
        .satisfies(
            expires -> {
              assertThat(attributes)
                  .containsExactlyInAnyOrder(
                      "Path=/api/auth",
                      "Max-Age=" + MAX_AGE_SECONDS,
                      "Secure",
                      "HttpOnly",
                      "SameSite=Lax",
                      expires);
              Instant expiration =
                  DateTimeFormatter.RFC_1123_DATE_TIME.parse(
                      expires.substring(EXPIRES_PREFIX.length()), Instant::from);
              assertThat(expiration)
                  .isBetween(
                      requestStarted.plusSeconds(MAX_AGE_SECONDS).truncatedTo(ChronoUnit.SECONDS),
                      responseReceived
                          .plusSeconds(MAX_AGE_SECONDS)
                          .truncatedTo(ChronoUnit.SECONDS));
            });
  }
}
