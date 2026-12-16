package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.response.LoginResponse;
import com.sisa.domain.auth.dto.response.LoginUserResponse;
import com.sisa.domain.auth.jwt.IssuedAccessToken;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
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
public class LoginSessionIssuer {

  private static final String TOKEN_TYPE = "Bearer";

  private final JwtTokenProvider jwtTokenProvider;

  private final RefreshTokenService refreshTokenService;

  private final RefreshTokenCookieFactory refreshTokenCookieFactory;

  private final Clock clock;

  public LoginSessionIssuer(
      JwtTokenProvider jwtTokenProvider,
      RefreshTokenService refreshTokenService,
      RefreshTokenCookieFactory refreshTokenCookieFactory,
      @Qualifier("jwtClock") Clock clock) {

    this.jwtTokenProvider = jwtTokenProvider;

    this.refreshTokenService = refreshTokenService;

    this.refreshTokenCookieFactory = refreshTokenCookieFactory;

    this.clock = clock;
  }

  // 認証済み会員に対して共通のログインセッションを発行する。
  // DBトランザクションの完了後にのみ呼び出す。
  @Transactional(propagation = Propagation.NEVER)
  public LoginResult issue(LoginUserResponse user) {

    IssuedRefreshToken refreshToken = null;

    try {

      IssuedAccessToken accessToken = jwtTokenProvider.issueAccessToken(user.userId());

      refreshToken = refreshTokenService.issueRefreshToken(user.userId());

      ResponseCookie refreshTokenCookie = refreshTokenCookieFactory.create(refreshToken);

      long expiresIn = remainingAccessTokenSeconds(accessToken);

      LoginResponse response =
          new LoginResponse(accessToken.tokenValue(), TOKEN_TYPE, expiresIn, user);

      return new LoginResult(response, refreshTokenCookie);

    } catch (RuntimeException exception) {

      revokeRefreshTokenOnFailure(refreshToken);

      // 認証方式ごとのエラー変換は呼び出し元で行う。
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
          "Refresh token cleanup after login failure "
              + "could not be completed. Exception type: {}",
          exception.getClass().getSimpleName());
    }
  }
}
