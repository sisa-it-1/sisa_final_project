package com.sisa.domain.auth.service;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.InitialVerificationCodeUnavailableException;
import com.sisa.domain.auth.repository.EmailVerificationRepository;
import com.sisa.domain.auth.verification.VerificationCodeGenerator;
import com.sisa.domain.auth.verification.VerificationCodeHasher;
import com.sisa.domain.auth.verification.VerificationResendResult;
import com.sisa.domain.auth.verification.VerificationResult;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailVerificationService {

  private static final int MAX_GENERATION_ATTEMPTS = 5;

  private final VerificationCodeGenerator codeGenerator;
  private final VerificationCodeHasher codeHasher;
  private final EmailVerificationRepository verificationRepository;

  public String issueCode(long userId) {

    validateUserId(userId);

    String code = codeGenerator.generate();

    String codeHash = codeHasher.hash(userId, code);

    if (!verificationRepository.save(userId, codeHash)) {
      throw new InitialVerificationCodeUnavailableException();
    }

    return code;
  }

  public String resendCode(long userId) {

    validateUserId(userId);

    for (int attempt = 0; attempt < MAX_GENERATION_ATTEMPTS; attempt++) {

      String code = codeGenerator.generate();

      String codeHash = codeHasher.hash(userId, code);

      VerificationResendResult result = resend(userId, codeHash);

      switch (result) {
        case SUCCESS -> {
          return code;
        }

        case DUPLICATE_CODE -> {
          continue;
        }

        case COOLDOWN -> throw new BusinessException(AuthErrorCode.VERIFICATION_RESEND_COOLDOWN);

        case LIMIT_EXCEEDED ->
            throw new BusinessException(AuthErrorCode.VERIFICATION_RESEND_LIMIT_EXCEEDED);
      }
    }

    throw new IllegalStateException("Failed to generate a new email verification code.");
  }

  public VerificationResult verifyCode(long userId, String code) {

    validateUserId(userId);

    String codeHash = codeHasher.hash(userId, code);

    return verificationRepository.verify(userId, codeHash);
  }

  private VerificationResendResult resend(long userId, String codeHash) {

    try {
      return verificationRepository.resend(userId, codeHash);

    } catch (RedisConnectionFailureException | QueryTimeoutException exception) {

      log.warn(
          "Email verification code resend failed due to a Redis infrastructure error. Exception type: {}",
          exception.getClass().getSimpleName());

      throw new BusinessException(AuthErrorCode.VERIFICATION_UNAVAILABLE);
    }
  }

  private static void validateUserId(long userId) {

    if (userId <= 0) {
      throw new IllegalArgumentException("User ID must be positive.");
    }
  }
}
