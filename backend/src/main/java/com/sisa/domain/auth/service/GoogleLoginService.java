package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.request.GoogleLoginRequest;
import com.sisa.domain.auth.dto.response.LoginUserResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class GoogleLoginService {

  private final GoogleAuthenticationService googleAuthenticationService;

  private final LoginSessionIssuer loginSessionIssuer;

  // Google認証およびDB Commitの完了後に
  // 共通ログインセッションを発行する。
  @Transactional(propagation = Propagation.NEVER)
  public LoginResult login(GoogleLoginRequest request, String challengeId) {

    try {

      AuthenticatedUser authenticated =
          googleAuthenticationService.authenticate(request.credential(), challengeId);

      LoginUserResponse user =
          new LoginUserResponse(
              authenticated.userId(),
              authenticated.email(),
              authenticated.displayName(),
              authenticated.status());

      return Objects.requireNonNull(loginSessionIssuer.issue(user));

    } catch (BusinessException exception) {

      throw exception;

    } catch (RuntimeException exception) {

      log.error(
          "Unexpected Google login operation failure. " + "Exception type: {}",
          exception.getClass().getSimpleName());

      throw new BusinessException(AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED);
    }
  }
}
