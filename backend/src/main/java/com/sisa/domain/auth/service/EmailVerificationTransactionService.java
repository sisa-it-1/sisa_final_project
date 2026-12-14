package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.request.VerifyEmailRequest;
import com.sisa.domain.auth.dto.response.VerifyEmailResponse;
import com.sisa.domain.auth.entity.LocalCredential;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.LocalCredentialRepository;
import com.sisa.domain.auth.verification.VerificationResult;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailVerificationTransactionService {

  private final UserRepository userRepository;
  private final LocalCredentialRepository localCredentialRepository;
  private final PasswordEncoder passwordEncoder;
  private final EmailVerificationService emailVerificationService;

  @Transactional
  public VerifyEmailResponse verifyEmail(VerifyEmailRequest request) {

    User user = findPendingUser(request.email());

    validatePassword(user.getId(), request.password());

    VerificationResult result = verifyCode(user.getId(), request.code());

    return switch (result) {
      case SUCCESS -> activateUser(user);

      case INVALID_CODE -> throw new BusinessException(AuthErrorCode.VERIFICATION_CODE_INVALID);

      case EXPIRED_OR_NOT_FOUND ->
          throw new BusinessException(AuthErrorCode.VERIFICATION_CODE_EXPIRED);

      case ATTEMPTS_EXCEEDED ->
          throw new BusinessException(AuthErrorCode.VERIFICATION_ATTEMPTS_EXCEEDED);
    };
  }

  private User findPendingUser(String email) {

    String normalizedEmail = User.normalizeEmail(email);

    User user =
        userRepository
            .findByEmailForUpdate(normalizedEmail)
            .orElseThrow(() -> new BusinessException(AuthErrorCode.EMAIL_VERIFICATION_FAILED));

    if (user.getStatus() != UserStatus.PENDING) {
      throw new BusinessException(AuthErrorCode.EMAIL_VERIFICATION_FAILED);
    }

    return user;
  }

  private void validatePassword(long userId, String rawPassword) {

    LocalCredential credential =
        localCredentialRepository
            .findById(userId)
            .orElseThrow(() -> new BusinessException(AuthErrorCode.EMAIL_VERIFICATION_FAILED));

    if (!passwordEncoder.matches(rawPassword, credential.getPasswordHash())) {

      throw new BusinessException(AuthErrorCode.EMAIL_VERIFICATION_FAILED);
    }
  }

  private VerificationResult verifyCode(long userId, String code) {

    try {
      return emailVerificationService.verifyCode(userId, code);

    } catch (RedisConnectionFailureException | QueryTimeoutException exception) {

      log.warn(
          "Email verification failed due to a Redis infrastructure error. Exception type: {}",
          exception.getClass().getSimpleName());

      throw new BusinessException(AuthErrorCode.VERIFICATION_UNAVAILABLE);
    }
  }

  private VerifyEmailResponse activateUser(User user) {

    user.verifyEmail(LocalDateTime.now());

    return new VerifyEmailResponse(
        user.getId(), user.getEmail(), user.getStatus(), user.getEmailVerifiedAt());
  }
}
