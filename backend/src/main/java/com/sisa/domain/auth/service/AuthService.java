package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.request.ResendVerificationRequest;
import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.request.VerifyEmailRequest;
import com.sisa.domain.auth.dto.response.ResendVerificationResponse;
import com.sisa.domain.auth.dto.response.SignupResponse;
import com.sisa.domain.auth.dto.response.VerifyEmailResponse;
import com.sisa.domain.auth.error.InitialVerificationCodeUnavailableException;
import com.sisa.domain.auth.verification.VerificationDeliveryStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.mail.error.MailErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

  private final SignupTransactionService signupTransactionService;

  private final InitialEmailVerificationTransactionService
      initialEmailVerificationTransactionService;

  private final VerificationMailService verificationMailService;

  private final EmailVerificationTransactionService emailVerificationTransactionService;

  private final EmailVerificationResendTransactionService emailVerificationResendTransactionService;

  @Transactional(propagation = Propagation.NEVER)
  public SignupResponse signup(SignupRequest request) {

    SignupTransactionResult result = signupTransactionService.signup(request);

    VerificationDeliveryStatus deliveryStatus =
        sendInitialVerificationEmail(result.userId(), result.email());

    return new SignupResponse(
        result.userId(), result.email(), result.displayName(), result.status(), deliveryStatus);
  }

  @Transactional(propagation = Propagation.NEVER)
  public VerifyEmailResponse verifyEmail(VerifyEmailRequest request) {

    return emailVerificationTransactionService.verifyEmail(request);
  }

  @Transactional(propagation = Propagation.NEVER)
  public ResendVerificationResponse resendVerificationCode(ResendVerificationRequest request) {

    ResendVerificationTransactionResult result =
        emailVerificationResendTransactionService.resendVerificationCode(
            request.email(), request.password());

    VerificationDeliveryStatus deliveryStatus =
        sendVerificationEmail(result.email(), result.verificationCode());

    return new ResendVerificationResponse(
        result.userId(), result.email(), result.status(), deliveryStatus);
  }

  private VerificationDeliveryStatus sendInitialVerificationEmail(long userId, String email) {

    String code;

    try {

      code = initialEmailVerificationTransactionService.issueCode(userId, email);

    } catch (InitialVerificationCodeUnavailableException exception) {

      log.warn("Initial email verification code issuance was skipped.");

      return VerificationDeliveryStatus.NOT_SENT;

    } catch (RedisConnectionFailureException | QueryTimeoutException exception) {

      log.warn(
          "Email verification code issuance failed. Exception type: {}",
          exception.getClass().getSimpleName());

      return VerificationDeliveryStatus.NOT_SENT;
    }

    return sendVerificationEmail(email, code);
  }

  private VerificationDeliveryStatus sendVerificationEmail(String email, String code) {

    try {

      verificationMailService.sendVerificationCode(email, code);

      return VerificationDeliveryStatus.SENT;

    } catch (BusinessException exception) {

      if (exception.getErrorCode() != MailErrorCode.MAIL_SEND_FAILED) {

        throw exception;
      }

      log.warn("Verification email delivery could not be confirmed.");

      return VerificationDeliveryStatus.NOT_CONFIRMED;
    }
  }
}
