package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.response.SignupResponse;
import com.sisa.domain.auth.entity.LocalCredential;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.LocalCredentialRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AuthService {

  private static final String EMAIL_UNIQUE_CONSTRAINT = "uk_users_email";
  private static final int MYSQL_DUPLICATE_KEY_ERROR = 1062;

  private final UserRepository userRepository;
  private final LocalCredentialRepository localCredentialRepository;
  private final PasswordEncoder passwordEncoder;

  @Transactional
  public SignupResponse signup(SignupRequest request) {
    String email = User.normalizeEmail(request.email());

    validateDuplicateEmail(email);

    String passwordHash = passwordEncoder.encode(request.password());

    User user = User.createPending(email, request.displayName());

    User savedUser = saveUser(user);

    LocalCredential credential = LocalCredential.create(savedUser, passwordHash);

    localCredentialRepository.saveAndFlush(credential);

    return SignupResponse.from(savedUser);
  }

  private void validateDuplicateEmail(String email) {
    if (userRepository.existsByEmail(email)) {
      throw new BusinessException(AuthErrorCode.EMAIL_ALREADY_EXISTS);
    }
  }

  private User saveUser(User user) {
    try {
      return userRepository.saveAndFlush(user);
    } catch (DataIntegrityViolationException exception) {
      if (isDuplicateEmailException(exception)) {
        throw new BusinessException(AuthErrorCode.EMAIL_ALREADY_EXISTS);
      }

      throw exception;
    }
  }

  private boolean isDuplicateEmailException(Throwable exception) {
    Throwable cause = exception;

    while (cause != null) {
      if (cause instanceof ConstraintViolationException violation) {
        String constraintName = violation.getConstraintName();

        return violation.getErrorCode() == MYSQL_DUPLICATE_KEY_ERROR
            && constraintName != null
            && (EMAIL_UNIQUE_CONSTRAINT.equalsIgnoreCase(constraintName)
                || ("users." + EMAIL_UNIQUE_CONSTRAINT).equalsIgnoreCase(constraintName));
      }

      cause = cause.getCause();
    }

    return false;
  }
}
