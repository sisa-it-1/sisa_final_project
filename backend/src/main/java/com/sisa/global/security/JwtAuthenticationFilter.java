package com.sisa.global.security;

import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.service.AuthenticatedUserService;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

@Slf4j
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

  private final BearerTokenResolver bearerTokenResolver;

  private final JwtTokenProvider jwtTokenProvider;

  private final AuthenticatedUserService authenticatedUserService;

  private final SecurityErrorResponseWriter errorResponseWriter;

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {

    return PublicApiEndpoints.MATCHER.matches(request);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {

    Optional<String> token;

    try {

      token = bearerTokenResolver.resolve(request);

      if (token.isPresent()) {

        authenticate(token.get());
      }

    } catch (BusinessException exception) {

      SecurityContextHolder.clearContext();

      errorResponseWriter.write(request, response, exception.getErrorCode());

      return;

    } catch (RuntimeException exception) {

      SecurityContextHolder.clearContext();

      log.error(
          "Unexpected JWT authentication failure. " + "Exception type: {}",
          exception.getClass().getSimpleName());

      errorResponseWriter.write(request, response, CommonErrorCode.INTERNAL_SERVER_ERROR);

      return;
    }

    if (token.isEmpty()) {

      filterChain.doFilter(request, response);

      return;
    }

    try {

      filterChain.doFilter(request, response);

    } finally {

      SecurityContextHolder.clearContext();
    }
  }

  private void authenticate(String token) {

    VerifiedAccessToken verifiedToken = jwtTokenProvider.verifyAccessToken(token);

    AuthenticatedUser loadedUser =
        Objects.requireNonNull(
            authenticatedUserService.load(verifiedToken.userId()),
            "Authenticated principal must not be null.");

    // JWTの会員IDとDBから取得した会員IDの整合性を確認する。
    if (!verifiedToken.userId().equals(loadedUser.userId())) {

      throw new IllegalStateException("Authenticated user ID mismatch.");
    }

    // 会員情報はDB、認証コンテキストは検証済みJWTを信頼する。
    AuthenticatedUser principal =
        new AuthenticatedUser(
            loadedUser.userId(),
            loadedUser.email(),
            loadedUser.displayName(),
            loadedUser.status(),
            verifiedToken.context().tenantContext());

    UsernamePasswordAuthenticationToken authentication =
        UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());

    authentication.setDetails(
        new AuthenticatedSession(
            verifiedToken.userId(),
            verifiedToken.context().sessionId(),
            verifiedToken.context().tenantContext()));

    SecurityContext context = SecurityContextHolder.createEmptyContext();

    context.setAuthentication(authentication);

    SecurityContextHolder.setContext(context);
  }
}
