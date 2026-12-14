package com.sisa.domain.auth.service;

import com.sisa.domain.auth.entity.LocalCredential;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.LocalCredentialRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EmailVerificationResendTransactionService {

  private final UserRepository userRepository;
  private final LocalCredentialRepository localCredentialRepository;
  private final PasswordEncoder passwordEncoder;
  private final EmailVerificationService emailVerificationService;

  @Transactional
  public ResendVerificationTransactionResult resendVerificationCode(String email, String password) {

    User user = findPendingUser(email);

    validatePassword(user.getId(), password);

    String verificationCode = emailVerificationService.resendCode(user.getId());

    return new ResendVerificationTransactionResult(
        user.getId(), user.getEmail(), user.getStatus(), verificationCode);
  }

  private User findPendingUser(String email) {

    String normalizedEmail = User.normalizeEmail(email);

    User user =
        userRepository
            .findByEmailForUpdate(normalizedEmail)
            .orElseThrow(() -> new BusinessException(AuthErrorCode.VERIFICATION_RESEND_FAILED));

    if (user.getStatus() != UserStatus.PENDING) {

      throw new BusinessException(AuthErrorCode.VERIFICATION_RESEND_FAILED);
    }

    return user;
  }

  private void validatePassword(long userId, String rawPassword) {

    LocalCredential credential =
        localCredentialRepository
            .findById(userId)
            .orElseThrow(() -> new BusinessException(AuthErrorCode.VERIFICATION_RESEND_FAILED));

    if (!passwordEncoder.matches(rawPassword, credential.getPasswordHash())) {

      throw new BusinessException(AuthErrorCode.VERIFICATION_RESEND_FAILED);
    }
  }
}
