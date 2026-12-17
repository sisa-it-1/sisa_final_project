package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.response.LoginUserResponse;
import com.sisa.domain.auth.dto.response.RefreshResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.IssuedAccessToken;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
import com.sisa.domain.auth.token.RotatedRefreshToken;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthScope;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class RefreshService {

  private static final String TOKEN_TYPE = "Bearer";

  private final RefreshTokenService refreshTokenService;

  private final AuthenticatedUserService authenticatedUserService;

  private final MembershipAccess membershipAccess;

  private final JwtTokenProvider jwtTokenProvider;

  private final RefreshTokenCookieFactory refreshTokenCookieFactory;

  private final Clock clock;

  public RefreshService(
      RefreshTokenService refreshTokenService,
      AuthenticatedUserService authenticatedUserService,
      MembershipAccess membershipAccess,
      JwtTokenProvider jwtTokenProvider,
      RefreshTokenCookieFactory refreshTokenCookieFactory,
      @Qualifier("jwtClock") Clock clock) {

    this.refreshTokenService = refreshTokenService;
    this.authenticatedUserService = authenticatedUserService;
    this.membershipAccess = membershipAccess;
    this.jwtTokenProvider = jwtTokenProvider;
    this.refreshTokenCookieFactory = refreshTokenCookieFactory;
    this.clock = clock;
  }

  @Transactional(propagation = Propagation.NEVER)
  public RefreshResult refresh(String tokenValue) {

    IssuedRefreshToken refreshToken = null;

    try {

      RotatedRefreshToken rotated = refreshTokenService.rotateRefreshToken(tokenValue);

      refreshToken = rotated.refreshToken();

      AuthenticatedUser authenticated = loadAuthenticatedUser(rotated.userId());

      // Redisに保存された会社コンテキストの所属状態を再検証する。
      requireActiveTenantMembership(rotated.userId(), rotated.tenantContext());

      LoginUserResponse user =
          new LoginUserResponse(
              authenticated.userId(),
              authenticated.email(),
              authenticated.displayName(),
              authenticated.status());

      AccessTokenContext context =
          new AccessTokenContext(rotated.tenantContext(), refreshToken.familyId());

      IssuedAccessToken accessToken =
          jwtTokenProvider.issueAccessToken(authenticated.userId(), context);

      ResponseCookie refreshTokenCookie = refreshTokenCookieFactory.create(refreshToken);

      long expiresIn = remainingAccessTokenSeconds(accessToken);

      RefreshResponse response =
          new RefreshResponse(
              accessToken.tokenValue(), TOKEN_TYPE, expiresIn, user, context.tenantContext());

      return new RefreshResult(response, refreshTokenCookie);

    } catch (BusinessException exception) {

      revokeRefreshTokenOnFailure(refreshToken);

      if (refreshToken == null || exception.getErrorCode() == AuthErrorCode.REFRESH_TOKEN_INVALID) {

        throw exception;
      }

      throw operationFailed(exception);

    } catch (RuntimeException exception) {

      revokeRefreshTokenOnFailure(refreshToken);

      throw operationFailed(exception);
    }
  }

  private void requireActiveTenantMembership(Long userId, TenantContext tenantContext) {

    if (tenantContext.scope() == AuthScope.ACCOUNT) {

      return;
    }

    try {

      membershipAccess.requireTenant(userId, tenantContext.tenantId());

    } catch (BusinessException exception) {

      if (exception.getErrorCode() == OrganizationErrorCode.MEMBERSHIP_REQUIRED
          || exception.getErrorCode() == OrganizationErrorCode.NOT_FOUND) {

        throw new BusinessException(AuthErrorCode.REFRESH_TOKEN_INVALID);
      }

      // 所属不正と内部障害を区別する。
      throw exception;
    }
  }

  private AuthenticatedUser loadAuthenticatedUser(long userId) {

    try {

      return authenticatedUserService.load(userId);

    } catch (BusinessException exception) {

      if (exception.getErrorCode() == AuthErrorCode.ACCESS_TOKEN_INVALID) {

        throw new BusinessException(AuthErrorCode.REFRESH_TOKEN_INVALID);
      }

      throw exception;
    }
  }

  private long remainingAccessTokenSeconds(IssuedAccessToken accessToken) {

    long remainingSeconds = Duration.between(clock.instant(), accessToken.expiresAt()).toSeconds();

    if (remainingSeconds <= 0) {

      throw new IllegalStateException("Access token has insufficient remaining lifetime.");
    }

    return remainingSeconds;
  }

  private void revokeRefreshTokenOnFailure(IssuedRefreshToken refreshToken) {

    if (refreshToken == null) {

      return;
    }

    try {

      refreshTokenService.revokeRefreshToken(refreshToken.tokenValue());

    } catch (RuntimeException exception) {

      log.warn(
          "Refresh token cleanup after refresh failure "
              + "could not be completed. Exception type: {}",
          exception.getClass().getSimpleName());
    }
  }

  private static BusinessException operationFailed(RuntimeException exception) {

    log.error(
        "Unexpected refresh operation failure. Exception type: {}",
        exception.getClass().getSimpleName());

    return new BusinessException(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);
  }
}
