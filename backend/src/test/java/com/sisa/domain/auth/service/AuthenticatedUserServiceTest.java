package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import com.sisa.global.error.ErrorCode;
import com.sisa.global.security.AuthenticatedUser;
import java.time.LocalDateTime;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

@ExtendWith(MockitoExtension.class)
@DisplayName("JWT認証用会員情報取得サービス単体テスト")
class AuthenticatedUserServiceTest {

  private static final Long USER_ID = 1L;

  private static final String EMAIL = "user@example.com";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String INTERNAL_ERROR_MARKER = "sensitive-database-error";

  private static final LocalDateTime VERIFIED_AT = LocalDateTime.of(2026, 12, 13, 10, 0);

  @Mock private UserRepository userRepository;

  @Mock private User user;

  private AuthenticatedUserService service;

  @BeforeEach
  void setUp() {

    service = new AuthenticatedUserService(userRepository);
  }

  @Test
  @DisplayName("メール認証済みACTIVE会員の認証情報を取得する")
  void loadsActiveUser() {

    mockActiveUser(EMAIL, DISPLAY_NAME);

    AuthenticatedUser result = service.load(USER_ID);

    assertThat(result.userId()).isEqualTo(USER_ID);

    assertThat(result.email()).isEqualTo(EMAIL);

    assertThat(result.displayName()).isEqualTo(DISPLAY_NAME);

    assertThat(result.status()).isEqualTo(UserStatus.ACTIVE);

    assertThat(result.getName()).isEqualTo(USER_ID.toString());

    assertThat(result.toString())
        .isEqualTo("AuthenticatedUser[REDACTED]")
        .doesNotContain(EMAIL, DISPLAY_NAME);

    verify(userRepository).findById(USER_ID);

    verifyNoMoreInteractions(userRepository);
  }

  @Test
  @DisplayName("会員が存在しない場合は認証を拒否する")
  void rejectsMissingUser() {

    when(userRepository.findById(USER_ID)).thenReturn(Optional.empty());

    assertAuthenticationFailure(() -> service.load(USER_ID), AuthErrorCode.ACCESS_TOKEN_INVALID);

    verify(userRepository).findById(USER_ID);

    verifyNoMoreInteractions(userRepository);

    verifyNoInteractions(user);
  }

  @ParameterizedTest
  @EnumSource(
      value = UserStatus.class,
      names = {"PENDING", "SUSPENDED"})
  @DisplayName("ACTIVE以外の会員のJWT認証を拒否する")
  void rejectsInactiveUser(UserStatus status) {

    when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

    when(user.getStatus()).thenReturn(status);

    assertAuthenticationFailure(() -> service.load(USER_ID), AuthErrorCode.ACCESS_TOKEN_INVALID);

    verify(userRepository).findById(USER_ID);

    verify(user).getStatus();

    verifyNoMoreInteractions(userRepository, user);
  }

  @Test
  @DisplayName("会員状態がnullの場合は認証を拒否する")
  void rejectsMissingUserStatus() {

    when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

    when(user.getStatus()).thenReturn(null);

    assertAuthenticationFailure(() -> service.load(USER_ID), AuthErrorCode.ACCESS_TOKEN_INVALID);

    verify(userRepository).findById(USER_ID);

    verify(user).getStatus();

    verifyNoMoreInteractions(userRepository, user);
  }

  @Test
  @DisplayName("メール認証日時が存在しないACTIVE会員を拒否する")
  void rejectsUnverifiedActiveUser() {

    when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

    when(user.getStatus()).thenReturn(UserStatus.ACTIVE);

    when(user.getEmailVerifiedAt()).thenReturn(null);

    assertAuthenticationFailure(() -> service.load(USER_ID), AuthErrorCode.ACCESS_TOKEN_INVALID);

    verify(userRepository).findById(USER_ID);

    verify(user).getStatus();

    verify(user).getEmailVerifiedAt();

    verifyNoMoreInteractions(userRepository, user);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
  @DisplayName("不正な会員IDの場合はDBへアクセスしない")
  void rejectsInvalidUserId(Long userId) {

    assertAuthenticationFailure(() -> service.load(userId), AuthErrorCode.ACCESS_TOKEN_INVALID);

    verifyNoInteractions(userRepository, user);
  }

  @Test
  @DisplayName("DB障害時は通常の認証失敗ではなく内部エラーとする")
  void handlesDatabaseFailure() {

    when(userRepository.findById(USER_ID))
        .thenThrow(new DataAccessResourceFailureException(INTERNAL_ERROR_MARKER + " " + EMAIL));

    assertAuthenticationFailure(() -> service.load(USER_ID), CommonErrorCode.INTERNAL_SERVER_ERROR);

    verify(userRepository).findById(USER_ID);

    verifyNoMoreInteractions(userRepository);

    verifyNoInteractions(user);
  }

  @Test
  @DisplayName("保存済みメールアドレスが不正な場合は内部エラーとする")
  void handlesInvalidStoredEmail() {

    mockActiveUser(null, DISPLAY_NAME);

    assertAuthenticationFailure(() -> service.load(USER_ID), CommonErrorCode.INTERNAL_SERVER_ERROR);

    verify(userRepository).findById(USER_ID);

    verifyNoMoreInteractions(userRepository);
  }

  @Test
  @DisplayName("保存済み表示名が不正な場合は内部エラーとする")
  void handlesInvalidStoredDisplayName() {

    mockActiveUser(EMAIL, " ");

    assertAuthenticationFailure(() -> service.load(USER_ID), CommonErrorCode.INTERNAL_SERVER_ERROR);

    verify(userRepository).findById(USER_ID);

    verifyNoMoreInteractions(userRepository);
  }

  @Test
  @DisplayName("認証処理ごとに現在の会員情報を再取得する")
  void reloadsUserForEveryAuthentication() {

    mockActiveUser(EMAIL, DISPLAY_NAME);

    assertThat(service.load(USER_ID).userId()).isEqualTo(USER_ID);

    // 初回認証後に会員が停止された状況を再現する。
    when(user.getStatus()).thenReturn(UserStatus.SUSPENDED);

    assertAuthenticationFailure(() -> service.load(USER_ID), AuthErrorCode.ACCESS_TOKEN_INVALID);

    verify(userRepository, times(2)).findById(USER_ID);

    verifyNoMoreInteractions(userRepository);
  }

  private void mockActiveUser(String email, String displayName) {

    when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

    when(user.getId()).thenReturn(USER_ID);

    when(user.getEmail()).thenReturn(email);

    when(user.getDisplayName()).thenReturn(displayName);

    when(user.getStatus()).thenReturn(UserStatus.ACTIVE);

    when(user.getEmailVerifiedAt()).thenReturn(VERIFIED_AT);
  }

  private static void assertAuthenticationFailure(
      ThrowingCallable action, ErrorCode expectedErrorCode) {

    assertThatThrownBy(action)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(expectedErrorCode);

              assertThat(exception.getMessage())
                  .isEqualTo(expectedErrorCode.getMessage())
                  .doesNotContain(EMAIL, DISPLAY_NAME, INTERNAL_ERROR_MARKER);

              assertThat(exception.getCause()).isNull();

              assertThat(exception.toString())
                  .doesNotContain(EMAIL, DISPLAY_NAME, INTERNAL_ERROR_MARKER);
            });
  }
}
