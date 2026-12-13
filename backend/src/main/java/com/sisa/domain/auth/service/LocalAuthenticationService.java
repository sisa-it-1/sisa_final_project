package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.request.LoginRequest;
import com.sisa.domain.auth.entity.LocalCredential;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.LocalCredentialRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class LocalAuthenticationService {

  private final LocalCredentialRepository localCredentialRepository;

  private final PasswordEncoder passwordEncoder;

  private final String dummyPasswordHash;

  public LocalAuthenticationService(
      LocalCredentialRepository localCredentialRepository, PasswordEncoder passwordEncoder) {

    this.localCredentialRepository = localCredentialRepository;

    this.passwordEncoder = passwordEncoder;

    this.dummyPasswordHash =
        Objects.requireNonNull(
            passwordEncoder.encode(UUID.randomUUID().toString()),
            "Dummy password hash must not be null.");
  }

  @Transactional(readOnly = true)
  public LocalAuthenticationResult authenticate(LoginRequest request) {

    Optional<LocalAuthenticationResult> result;

    try {

      result = authenticateInternal(request);

    } catch (RuntimeException exception) {

      log.error(
          "Unexpected local authentication failure. " + "Exception type: {}",
          exception.getClass().getSimpleName());

      throw new BusinessException(AuthErrorCode.LOGIN_OPERATION_FAILED);
    }

    return result.orElseThrow(() -> new BusinessException(AuthErrorCode.LOGIN_FAILED));
  }

  private Optional<LocalAuthenticationResult> authenticateInternal(LoginRequest request) {

    Optional<LocalCredential> credential =
        localCredentialRepository.findByUserEmail(request.email());

    String passwordHash =
        credential.isPresent()
            ? Objects.requireNonNull(
                credential.get().getPasswordHash(), "Stored password hash must not be null.")
            : dummyPasswordHash;

    boolean passwordMatches = passwordEncoder.matches(request.password(), passwordHash);

    if (!passwordMatches || credential.isEmpty()) {

      return Optional.empty();
    }

    User user = credential.get().getUser();

    UserStatus status = user.getStatus();

    if (status != UserStatus.ACTIVE || user.getEmailVerifiedAt() == null) {

      return Optional.empty();
    }

    return Optional.of(
        new LocalAuthenticationResult(
            user.getId(), user.getEmail(), user.getDisplayName(), status));
  }
}
