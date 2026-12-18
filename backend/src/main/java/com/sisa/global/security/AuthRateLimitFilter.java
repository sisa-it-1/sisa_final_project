package com.sisa.global.security;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.AuthRateLimitExceededException;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.service.AuthRateLimitService;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Slf4j
@Component
@RequiredArgsConstructor
public class AuthRateLimitFilter extends OncePerRequestFilter {

  private static final RequestMatcher SIGNUP_MATCHER =
      PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/signup");

  private static final RequestMatcher VERIFY_EMAIL_MATCHER =
      PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/verify-email");

  private static final RequestMatcher RESEND_MATCHER =
      PathPatternRequestMatcher.withDefaults()
          .matcher(HttpMethod.POST, "/api/auth/resend-verification-code");

  private static final RequestMatcher LOGIN_MATCHER =
      PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/login");

  private static final RequestMatcher REFRESH_MATCHER =
      PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/refresh");

  private static final RequestMatcher LOGOUT_MATCHER =
      PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/logout");

  private static final RequestMatcher GOOGLE_CHALLENGE_MATCHER =
      PathPatternRequestMatcher.withDefaults()
          .matcher(HttpMethod.POST, "/api/auth/google/challenge");

  private static final RequestMatcher GOOGLE_LOGIN_MATCHER =
      PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/google/login");

  private static final RequestMatcher TENANT_CONTEXT_POST_MATCHER =
      PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/tenant-context");

  private static final RequestMatcher TENANT_CONTEXT_DELETE_MATCHER =
      PathPatternRequestMatcher.withDefaults()
          .matcher(HttpMethod.DELETE, "/api/auth/tenant-context");

  private final AuthRateLimitService rateLimitService;

  private final ClientIpResolver clientIpResolver;

  private final SecurityErrorResponseWriter errorResponseWriter;

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {

    AuthRateLimitEndpoint endpoint = resolveEndpoint(request);

    if (endpoint == null) {

      filterChain.doFilter(request, response);

      return;
    }

    try {

      String clientIp = clientIpResolver.resolve(request);

      rateLimitService.checkIp(endpoint, clientIp);

    } catch (AuthRateLimitExceededException exception) {

      errorResponseWriter.write(
          request, response, AuthErrorCode.RATE_LIMIT_EXCEEDED, exception.getRetryAfterSeconds());

      return;

    } catch (BusinessException exception) {

      errorResponseWriter.write(request, response, exception.getErrorCode());

      return;

    } catch (RuntimeException exception) {

      log.error(
          "Unexpected auth rate limit filter error." + " Endpoint: {}, exception type: {}",
          endpoint,
          exception.getClass().getSimpleName());

      errorResponseWriter.write(request, response, CommonErrorCode.INTERNAL_SERVER_ERROR);

      return;
    }

    filterChain.doFilter(request, response);
  }

  private static AuthRateLimitEndpoint resolveEndpoint(HttpServletRequest request) {

    if (SIGNUP_MATCHER.matches(request)) {

      return AuthRateLimitEndpoint.SIGNUP;
    }

    if (VERIFY_EMAIL_MATCHER.matches(request)) {

      return AuthRateLimitEndpoint.VERIFY_EMAIL;
    }

    if (RESEND_MATCHER.matches(request)) {

      return AuthRateLimitEndpoint.RESEND_VERIFICATION_CODE;
    }

    if (LOGIN_MATCHER.matches(request)) {

      return AuthRateLimitEndpoint.LOGIN;
    }

    if (GOOGLE_CHALLENGE_MATCHER.matches(request)) {

      return AuthRateLimitEndpoint.GOOGLE_CHALLENGE;
    }

    if (GOOGLE_LOGIN_MATCHER.matches(request)) {

      return AuthRateLimitEndpoint.GOOGLE_LOGIN;
    }

    if (REFRESH_MATCHER.matches(request)) {

      return AuthRateLimitEndpoint.REFRESH;
    }

    if (LOGOUT_MATCHER.matches(request)) {

      return AuthRateLimitEndpoint.LOGOUT;
    }

    if (TENANT_CONTEXT_POST_MATCHER.matches(request)
        || TENANT_CONTEXT_DELETE_MATCHER.matches(request)) {
      return AuthRateLimitEndpoint.TENANT_CONTEXT;
    }

    return null;
  }
}
