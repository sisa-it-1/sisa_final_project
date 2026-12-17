package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.request.LoginRequest;
import com.sisa.domain.auth.dto.response.LoginUserResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class LoginService {

  private final LocalAuthenticationService localAuthenticationService;

  private final LoginSessionIssuer loginSessionIssuer;

  // Local認証の完了後、共通コンポーネントで
  // ログインセッションを発行する。
  @Transactional(propagation = Propagation.NEVER)
  public LoginResult login(LoginRequest request) {

    try {

      LocalAuthenticationResult authenticated = localAuthenticationService.authenticate(request);

      LoginUserResponse user =
          new LoginUserResponse(
              authenticated.userId(),
              authenticated.email(),
              authenticated.displayName(),
              authenticated.status());

      return loginSessionIssuer.issue(user);

    } catch (BusinessException exception) {

      throw exception;

    } catch (RuntimeException exception) {

      log.error(
          "Unexpected login operation failure. " + "Exception type: {}",
          exception.getClass().getSimpleName());

      throw new BusinessException(AuthErrorCode.LOGIN_OPERATION_FAILED);
    }
  }
}
