package com.sisa.domain.auth.service;

import com.sisa.domain.auth.entity.OAuthAccount;
import com.sisa.domain.auth.entity.OAuthProvider;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.google.GoogleIdentity;
import com.sisa.domain.auth.repository.OAuthAccountRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GoogleAuthenticationTransactionService {

  private static final int MYSQL_DUPLICATE_KEY_ERROR = 1062;

  private static final String EMAIL_UNIQUE_CONSTRAINT = "uk_users_email";

  private static final String SUBJECT_UNIQUE_CONSTRAINT = "uk_oauth_accounts_provider_subject";

  private final UserRepository userRepository;

  private final OAuthAccountRepository oauthAccountRepository;

  private final Clock clock;

  public GoogleAuthenticationTransactionService(
      UserRepository userRepository,
      OAuthAccountRepository oauthAccountRepository,
      @Qualifier("jwtClock") Clock clock) {

    this.userRepository = userRepository;

    this.oauthAccountRepository = oauthAccountRepository;

    this.clock = clock;
  }

  // ID TokenおよびChallengeの検証が完了した後に呼び出す。
  // このトランザクション内ではRedisセッションを発行しない。
  @Transactional
  public AuthenticatedUser authenticate(GoogleIdentity identity) {

    Objects.requireNonNull(identity, "Verified Google identity must not be null.");

    Optional<OAuthAccount> existingAccount =
        oauthAccountRepository.findByProviderAndProviderSubject(
            OAuthProvider.GOOGLE, identity.subject());

    if (existingAccount.isPresent()) {

      return toAuthenticatedUser(existingAccount.get().getUser());
    }

    return register(identity);
  }

  private AuthenticatedUser register(GoogleIdentity identity) {

    String email = User.normalizeEmail(identity.email());

    // メールアドレスによる既存会員への自動連携は禁止する。
    if (userRepository.existsByEmail(email)) {

      throw new BusinessException(AuthErrorCode.EMAIL_ALREADY_EXISTS);
    }

    LocalDateTime verifiedAt = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

    User user = User.createVerified(email, identity.displayName(), verifiedAt);

    User savedUser = saveUser(user);

    OAuthAccount account = OAuthAccount.create(savedUser, OAuthProvider.GOOGLE, identity.subject());

    saveOAuthAccount(account);

    return toAuthenticatedUser(savedUser);
  }

  private User saveUser(User user) {

    try {

      return userRepository.saveAndFlush(user);

    } catch (DataIntegrityViolationException exception) {

      if (isDuplicateKey(exception, "users", EMAIL_UNIQUE_CONSTRAINT)) {

        throw new BusinessException(AuthErrorCode.EMAIL_ALREADY_EXISTS);
      }

      throw exception;
    }
  }

  private void saveOAuthAccount(OAuthAccount account) {

    try {

      oauthAccountRepository.saveAndFlush(account);

    } catch (DataIntegrityViolationException exception) {

      if (isDuplicateKey(exception, "oauth_accounts", SUBJECT_UNIQUE_CONSTRAINT)) {

        throw new BusinessException(AuthErrorCode.GOOGLE_ACCOUNT_CONFLICT);
      }

      throw exception;
    }
  }

  private static AuthenticatedUser toAuthenticatedUser(User user) {

    if (!user.isActive() || user.getEmailVerifiedAt() == null) {

      throw new BusinessException(AuthErrorCode.GOOGLE_LOGIN_FAILED);
    }

    // Googleから受信したメールアドレスや表示名で
    // 既存会員情報を自動更新しない。
    return new AuthenticatedUser(
        user.getId(), user.getEmail(), user.getDisplayName(), user.getStatus());
  }

  private static boolean isDuplicateKey(
      Throwable exception, String tableName, String constraintName) {

    for (int depth = 0;
        exception != null && depth < 16;
        depth++, exception = exception.getCause()) {

      if (exception instanceof ConstraintViolationException violation) {

        String actualConstraint = violation.getConstraintName();

        return violation.getErrorCode() == MYSQL_DUPLICATE_KEY_ERROR
            && actualConstraint != null
            && (constraintName.equalsIgnoreCase(actualConstraint)
                || (tableName + "." + constraintName).equalsIgnoreCase(actualConstraint));
      }
    }

    return false;
  }
}
