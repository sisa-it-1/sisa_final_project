package com.sisa.domain.auth.service;

import com.sisa.domain.auth.error.InitialVerificationCodeUnavailableException;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class InitialEmailVerificationTransactionService {

  private final UserRepository userRepository;
  private final EmailVerificationService emailVerificationService;

  @Transactional
  public String issueCode(long userId, String email) {

    String normalizedEmail = User.normalizeEmail(email);

    User user =
        userRepository
            .findByEmailForUpdate(normalizedEmail)
            .orElseThrow(InitialVerificationCodeUnavailableException::new);

    if (user.getId() != userId || user.getStatus() != UserStatus.PENDING) {

      throw new InitialVerificationCodeUnavailableException();
    }

    return emailVerificationService.issueCode(userId);
  }
}
