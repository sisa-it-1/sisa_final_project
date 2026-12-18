package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.response.LoginUserResponse;
import com.sisa.domain.auth.dto.response.RefreshResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.IssuedAccessToken;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RotatedRefreshToken;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class TenantContextService {

  private final TenantContextAccessValidator accessValidator;
  private final RefreshTokenService refreshTokenService;
  private final JwtTokenProvider jwtTokenProvider;
  private final RefreshTokenCookieFactory refreshTokenCookieFactory;
  private final Clock clock;

  public TenantContextService(
      TenantContextAccessValidator accessValidator,
      RefreshTokenService refreshTokenService,
      JwtTokenProvider jwtTokenProvider,
      RefreshTokenCookieFactory refreshTokenCookieFactory,
      @Qualifier("jwtClock") Clock clock) {
    this.accessValidator = accessValidator;
    this.refreshTokenService = refreshTokenService;
    this.jwtTokenProvider = jwtTokenProvider;
    this.refreshTokenCookieFactory = refreshTokenCookieFactory;
    this.clock = clock;
  }

  /** Changes the authenticated session context and assembles the existing refresh response. */
  @Transactional(propagation = Propagation.NEVER)
  public RefreshResult changeTenantContext(
      String tokenValue, AuthenticatedSession session, TenantContext target) {

    // issueTokens owns compensation until it returns successfully.
    IssuedContext issued = issueTokens(tokenValue, session, target);
    try {
      ResponseCookie cookie =
          Objects.requireNonNull(
              refreshTokenCookieFactory.create(issued.refreshToken()),
              "Missing refresh token cookie.");
      IssuedAccessToken access = issued.accessToken();
      Instant now = clock.instant();
      if (access.issuedAt().isAfter(now)) {
        throw new IllegalStateException("Access token issuance time is invalid.");
      }
      long expiresIn = Duration.between(now, access.expiresAt()).toSeconds();
      if (expiresIn <= 0) {
        throw new IllegalStateException("Access token has insufficient remaining lifetime.");
      }
      AuthenticatedUser authenticated = issued.user();
      LoginUserResponse user =
          new LoginUserResponse(
              authenticated.userId(),
              authenticated.email(),
              authenticated.displayName(),
              authenticated.status());
      RefreshResponse response =
          new RefreshResponse(
              access.tokenValue(), "Bearer", expiresIn, user, issued.tenantContext());
      return new RefreshResult(response, cookie);
    } catch (RuntimeException exception) {
      // Only the successfully rotated token is eligible for compensation here.
      revokeAfterFailure(issued.refreshToken());
      throw operationFailed(exception);
    }
  }

  // HTTP公開契約ではなく、Cookieと応答を組み立てる処理の内部ステップ。
  IssuedContext issueTokens(String tokenValue, AuthenticatedSession session, TenantContext target) {

    if (!RefreshTokenGenerator.isValidToken(tokenValue)) {
      throw new BusinessException(AuthErrorCode.REFRESH_TOKEN_INVALID);
    }

    IssuedRefreshToken refreshToken = null;
    try {
      Objects.requireNonNull(session, "Authenticated session must not be null.");
      Objects.requireNonNull(target, "Target tenant context must not be null.");

      AuthenticatedUser user = accessValidator.authorize(session, target);
      RotatedRefreshToken rotated =
          refreshTokenService.changeTenantContext(tokenValue, session, target);
      IssuedRefreshToken candidate = rotated.refreshToken();

      // 別Familyや旧Tokenを補償処理に使用しない。
      if (rotated.userId() != session.userId()
          || !session.sessionId().equals(candidate.familyId())
          || !RefreshTokenGenerator.isValidToken(candidate.tokenValue())
          || tokenValue.equals(candidate.tokenValue())) {
        throw new IllegalStateException("Invalid rotated session identity.");
      }
      refreshToken = candidate;
      if (!target.equals(rotated.tenantContext())) {
        throw new IllegalStateException("Invalid rotated tenant context.");
      }

      AccessTokenContext context =
          new AccessTokenContext(rotated.tenantContext(), refreshToken.familyId());
      IssuedAccessToken accessToken = jwtTokenProvider.issueAccessToken(user.userId(), context);
      if (accessToken == null
          || accessToken.tokenValue() == null
          || accessToken.tokenValue().isBlank()) {
        throw new IllegalStateException("Invalid access token issuance result.");
      }
      return new IssuedContext(user, accessToken, refreshToken, context.tenantContext());

    } catch (BusinessException exception) {
      if (refreshToken == null) {
        throw exception;
      }
      revokeAfterFailure(refreshToken);
      throw operationFailed(exception);
    } catch (RuntimeException exception) {
      revokeAfterFailure(refreshToken);
      throw operationFailed(exception);
    }
  }

  void revokeAfterFailure(IssuedRefreshToken refreshToken) {
    if (refreshToken == null) {
      return;
    }
    try {
      refreshTokenService.revokeRefreshToken(refreshToken.tokenValue());
    } catch (RuntimeException exception) {
      log.warn(
          "Tenant context cleanup could not be completed. Exception type: {}",
          exception.getClass().getSimpleName());
    }
  }

  private static BusinessException operationFailed(RuntimeException exception) {
    log.error(
        "Tenant context operation failed. Exception type: {}",
        exception.getClass().getSimpleName());
    return new BusinessException(AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
  }

  record IssuedContext(
      AuthenticatedUser user,
      IssuedAccessToken accessToken,
      IssuedRefreshToken refreshToken,
      TenantContext tenantContext) {
    @Override
    public String toString() {
      return "IssuedContext[REDACTED]";
    }
  }
}
