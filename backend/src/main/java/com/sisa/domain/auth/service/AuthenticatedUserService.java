package com.sisa.domain.auth.service;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import com.sisa.global.security.AuthenticatedUser;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthenticatedUserService {

  private final UserRepository userRepository;

  @Transactional(readOnly = true)
  public AuthenticatedUser load(Long userId) {

    if (userId == null || userId <= 0) {

      throw new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID);
    }

    Optional<AuthenticatedUser> result;

    try {

      result =
          userRepository
              .findById(userId)
              .filter(AuthenticatedUserService::isAuthenticatable)
              .map(AuthenticatedUserService::toAuthenticatedUser);

    } catch (RuntimeException exception) {

      log.error(
          "Unexpected authenticated user lookup failure. " + "Exception type: {}",
          exception.getClass().getSimpleName());

      throw new BusinessException(CommonErrorCode.INTERNAL_SERVER_ERROR);
    }

    return result.orElseThrow(() -> new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID));
  }

  private static boolean isAuthenticatable(User user) {

    return user.getStatus() == UserStatus.ACTIVE && user.getEmailVerifiedAt() != null;
  }

  private static AuthenticatedUser toAuthenticatedUser(User user) {

    return new AuthenticatedUser(
        user.getId(), user.getEmail(), user.getDisplayName(), user.getStatus());
  }
}
