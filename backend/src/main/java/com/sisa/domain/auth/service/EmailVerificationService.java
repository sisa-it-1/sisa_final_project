package com.sisa.domain.auth.service;

import com.sisa.domain.auth.repository.EmailVerificationRepository;
import com.sisa.domain.auth.verification.VerificationCodeGenerator;
import com.sisa.domain.auth.verification.VerificationCodeHasher;
import com.sisa.domain.auth.verification.VerificationResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class EmailVerificationService {

  private static final int MAX_GENERATION_ATTEMPTS = 5;

  private final VerificationCodeGenerator codeGenerator;
  private final VerificationCodeHasher codeHasher;
  private final EmailVerificationRepository verificationRepository;

  public String issueCode(long userId) {
    validateUserId(userId);

    for (int attempt = 0; attempt < MAX_GENERATION_ATTEMPTS; attempt++) {
      String code = codeGenerator.generate();
      String codeHash = codeHasher.hash(userId, code);

      if (verificationRepository.save(userId, codeHash)) {
        return code;
      }
    }

    throw new IllegalStateException("Failed to generate a new email verification code.");
  }

  public VerificationResult verifyCode(long userId, String code) {
    validateUserId(userId);

    String codeHash = codeHasher.hash(userId, code);

    return verificationRepository.verify(userId, codeHash);
  }

  private static void validateUserId(long userId) {
    if (userId <= 0) {
      throw new IllegalArgumentException("User ID must be positive.");
    }
  }
}
