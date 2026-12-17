package com.sisa.domain.auth.service;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.global.error.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class LogoutService {

  private final RefreshTokenCookieResolver refreshTokenCookieResolver;

  private final RefreshTokenService refreshTokenService;

  private final RefreshTokenCookieFactory refreshTokenCookieFactory;

  public LogoutService(
      RefreshTokenCookieResolver refreshTokenCookieResolver,
      RefreshTokenService refreshTokenService,
      RefreshTokenCookieFactory refreshTokenCookieFactory) {

    this.refreshTokenCookieResolver = refreshTokenCookieResolver;
    this.refreshTokenService = refreshTokenService;
    this.refreshTokenCookieFactory = refreshTokenCookieFactory;
  }

  @Transactional(propagation = Propagation.NEVER)
  public ResponseCookie logout(HttpServletRequest request) {

    String tokenValue = resolveToken(request);

    if (tokenValue != null) {

      revokeFamily(tokenValue);
    }

    try {

      return refreshTokenCookieFactory.createDeletionCookie();

    } catch (RuntimeException exception) {

      throw operationFailed(exception);
    }
  }

  private String resolveToken(HttpServletRequest request) {

    try {

      return refreshTokenCookieResolver.resolve(request);

    } catch (BusinessException exception) {

      if (exception.getErrorCode() == AuthErrorCode.REFRESH_TOKEN_INVALID) {

        // Cookieの欠落・不正形式・重複時はFamilyを特定できない。
        return null;
      }

      throw operationFailed(exception);

    } catch (RuntimeException exception) {

      throw operationFailed(exception);
    }
  }

  private void revokeFamily(String tokenValue) {

    try {

      // USED TokenでもFamilyを失効できるため事前検証は行わない。
      // 既に失効済み、または存在しない場合も正常終了とする。
      refreshTokenService.revokeRefreshToken(tokenValue);

    } catch (BusinessException exception) {

      if (exception.getErrorCode() == AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE
          || exception.getErrorCode() == AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED) {

        throw exception;
      }

      throw operationFailed(exception);

    } catch (RuntimeException exception) {

      throw operationFailed(exception);
    }
  }

  private static BusinessException operationFailed(RuntimeException exception) {

    log.error(
        "Unexpected logout operation failure. Exception type: {}",
        exception.getClass().getSimpleName());

    return new BusinessException(AuthErrorCode.LOGOUT_OPERATION_FAILED);
  }
}
