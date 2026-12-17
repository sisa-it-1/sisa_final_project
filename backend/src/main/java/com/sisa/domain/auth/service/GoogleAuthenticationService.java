package com.sisa.domain.auth.service;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.google.GoogleIdTokenVerifier;
import com.sisa.domain.auth.google.GoogleIdentity;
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
public class GoogleAuthenticationService {

  private final GoogleIdTokenVerifier googleIdTokenVerifier;

  private final GoogleChallengeService googleChallengeService;

  private final GoogleAuthenticationTransactionService googleAuthenticationTransactionService;

  // 外部通信とChallenge消費はDBトランザクションの外で実行する。
  // DB Commitが完了した会員情報のみを呼び出し元へ返す。
  @Transactional(propagation = Propagation.NEVER)
  public AuthenticatedUser authenticate(String credential, String challengeId) {

    try {

      GoogleIdentity identity =
          Objects.requireNonNull(
              googleIdTokenVerifier.verify(credential),
              "Verified Google identity must not be null.");

      googleChallengeService.consume(challengeId, identity.nonce());

      return Objects.requireNonNull(
          googleAuthenticationTransactionService.authenticate(identity),
          "Authenticated Google user must not be null.");

    } catch (BusinessException exception) {

      throw exception;

    } catch (RuntimeException exception) {

      log.error(
          "Unexpected Google authentication failure. " + "Exception type: {}",
          exception.getClass().getSimpleName());

      throw new BusinessException(AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED);
    }
  }
}
