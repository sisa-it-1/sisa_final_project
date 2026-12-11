package com.sisa.domain.auth.ratelimit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum RateLimitScope {
  IP("ip"),
  EMAIL("email");

  private final String key;
}
