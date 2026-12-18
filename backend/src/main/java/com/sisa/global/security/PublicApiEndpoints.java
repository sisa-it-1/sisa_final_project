package com.sisa.global.security;

import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

final class PublicApiEndpoints {

  static final RequestMatcher MATCHER =
      new OrRequestMatcher(
          PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/actuator/health"),
          PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/api/auth/csrf"),
          PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/signup"),
          PathPatternRequestMatcher.withDefaults()
              .matcher(HttpMethod.POST, "/api/auth/verify-email"),
          PathPatternRequestMatcher.withDefaults()
              .matcher(HttpMethod.POST, "/api/auth/resend-verification-code"),
          PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/login"),
          PathPatternRequestMatcher.withDefaults()
              .matcher(HttpMethod.POST, "/api/auth/google/challenge"),
          PathPatternRequestMatcher.withDefaults()
              .matcher(HttpMethod.POST, "/api/auth/google/login"),
          PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/refresh"),
          PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/logout"));

  private PublicApiEndpoints() {}
}
