package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.request.LoginRequest;
import com.sisa.domain.auth.dto.response.LoginResponse;
import com.sisa.domain.auth.dto.response.LoginUserResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.IssuedAccessToken;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
import com.sisa.global.error.BusinessException;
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
public class LoginService {

  private static final String TOKEN_TYPE = "Bearer";

  private final LocalAuthenticationService localAuthenticationService;

  private final JwtTokenProvider jwtTokenProvider;

  private final RefreshTokenService refreshTokenService;

  private final RefreshTokenCookieFactory refreshTokenCookieFactory;

  private final Clock clock;

  public LoginService(
      LocalAuthenticationService localAuthenticationService,
      JwtTokenProvider jwtTokenProvider,
      RefreshTokenService refreshTokenService,
      RefreshTokenCookieFactory refreshTokenCookieFactory,
      @Qualifier("jwtClock") Clock clock) {

    this.localAuthenticationService = localAuthenticationService;

    this.jwtTokenProvider = jwtTokenProvider;

    this.refreshTokenService = refreshTokenService;

    this.refreshTokenCookieFactory = refreshTokenCookieFactory;

    this.clock = clock;
  }

  @Transactional(propagation = Propagation.NEVER)
  public LoginResult login(LoginRequest request) {

    IssuedRefreshToken refreshToken = null;

    try {

      LocalAuthenticationResult authenticated = localAuthenticationService.authenticate(request);

      LoginUserResponse user =
          new LoginUserResponse(
              authenticated.userId(),
              authenticated.email(),
              authenticated.displayName(),
              authenticated.status());

      IssuedAccessToken accessToken = jwtTokenProvider.issueAccessToken(authenticated.userId());

      refreshToken = refreshTokenService.issueRefreshToken(authenticated.userId());

      ResponseCookie refreshTokenCookie = refreshTokenCookieFactory.create(refreshToken);

      long expiresIn = remainingAccessTokenSeconds(accessToken);

      LoginResponse response =
          new LoginResponse(accessToken.tokenValue(), TOKEN_TYPE, expiresIn, user);

      return new LoginResult(response, refreshTokenCookie);

    } catch (BusinessException exception) {

      revokeRefreshTokenOnFailure(refreshToken);

      throw exception;

    } catch (RuntimeException exception) {

      revokeRefreshTokenOnFailure(refreshToken);

      log.error(
          "Unexpected login operation failure. " + "Exception type: {}",
          exception.getClass().getSimpleName());

      throw new BusinessException(AuthErrorCode.LOGIN_OPERATION_FAILED);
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
          "Refresh token cleanup after login failure "
              + "could not be completed. Exception type: {}",
          exception.getClass().getSimpleName());
    }
  }
}
