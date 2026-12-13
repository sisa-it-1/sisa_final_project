package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.dto.request.LoginRequest;
import com.sisa.domain.auth.entity.LocalCredential;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.LocalCredentialRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import java.time.LocalDateTime;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
@DisplayName("Local認証サービス単体テスト")
class LocalAuthenticationServiceTest {

  private static final Long USER_ID = 1L;

  private static final String EMAIL = "user@example.com";

  private static final String PASSWORD = "TestPassword123!";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String PASSWORD_HASH = "test-password-hash";

  private static final String DUMMY_HASH = "test-dummy-password-hash";

  private static final LocalDateTime VERIFIED_AT = LocalDateTime.of(2026, 12, 13, 10, 0);

  private static final LoginRequest REQUEST = new LoginRequest(EMAIL, PASSWORD);

  @Mock private LocalCredentialRepository localCredentialRepository;

  @Mock private PasswordEncoder passwordEncoder;

  @Mock private LocalCredential credential;

  @Mock private User user;

  private LocalAuthenticationService service;

  @BeforeEach
  void setUp() {

    when(passwordEncoder.encode(anyString())).thenReturn(DUMMY_HASH);

    service = new LocalAuthenticationService(localCredentialRepository, passwordEncoder);
  }

  @Test
  @DisplayName("ACTIVE会員のLocal認証に成功する")
  void authenticatesActiveUser() {

    mockCredentialLookup();

    when(passwordEncoder.matches(PASSWORD, PASSWORD_HASH)).thenReturn(true);

    when(credential.getUser()).thenReturn(user);

    when(user.getId()).thenReturn(USER_ID);

    when(user.getEmail()).thenReturn(EMAIL);

    when(user.getDisplayName()).thenReturn(DISPLAY_NAME);

    when(user.getStatus()).thenReturn(UserStatus.ACTIVE);

    when(user.getEmailVerifiedAt()).thenReturn(VERIFIED_AT);

    LoginRequest normalizedRequest = new LoginRequest("  USER@EXAMPLE.COM  ", PASSWORD);

    LocalAuthenticationResult result = service.authenticate(normalizedRequest);

    assertThat(result.userId()).isEqualTo(USER_ID);

    assertThat(result.email()).isEqualTo(EMAIL);

    assertThat(result.displayName()).isEqualTo(DISPLAY_NAME);

    assertThat(result.status()).isEqualTo(UserStatus.ACTIVE);

    assertThat(result.toString())
        .isEqualTo("LocalAuthenticationResult[REDACTED]")
        .doesNotContain(EMAIL, PASSWORD, PASSWORD_HASH, DISPLAY_NAME);

    verify(localCredentialRepository).findByUserEmail(EMAIL);

    verify(passwordEncoder).encode(anyString());

    verify(passwordEncoder).matches(PASSWORD, PASSWORD_HASH);

    verifyNoMoreInteractions(localCredentialRepository, passwordEncoder);
  }

  @Test
  @DisplayName("パスワード不一致の場合は認証を拒否する")
  void rejectsIncorrectPassword() {

    mockCredentialLookup();

    when(passwordEncoder.matches(PASSWORD, PASSWORD_HASH)).thenReturn(false);

    assertAuthenticationFailure(() -> service.authenticate(REQUEST), AuthErrorCode.LOGIN_FAILED);

    verify(passwordEncoder).matches(PASSWORD, PASSWORD_HASH);

    verifyNoInteractions(user);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("認証情報が存在しない場合もDummy Hashを検証する")
  void rejectsMissingCredential(boolean dummyPasswordMatches) {

    when(localCredentialRepository.findByUserEmail(EMAIL)).thenReturn(Optional.empty());

    when(passwordEncoder.matches(PASSWORD, DUMMY_HASH)).thenReturn(dummyPasswordMatches);

    assertAuthenticationFailure(() -> service.authenticate(REQUEST), AuthErrorCode.LOGIN_FAILED);

    verify(localCredentialRepository).findByUserEmail(EMAIL);

    verify(passwordEncoder).encode(anyString());

    verify(passwordEncoder).matches(PASSWORD, DUMMY_HASH);

    verifyNoMoreInteractions(localCredentialRepository, passwordEncoder);

    verifyNoInteractions(credential, user);
  }

  @ParameterizedTest
  @EnumSource(
      value = UserStatus.class,
      names = {"PENDING", "SUSPENDED"})
  @DisplayName("ACTIVE以外の会員はパスワード一致後も拒否する")
  void rejectsInactiveUser(UserStatus status) {

    mockCredentialLookup();

    when(passwordEncoder.matches(PASSWORD, PASSWORD_HASH)).thenReturn(true);

    when(credential.getUser()).thenReturn(user);

    when(user.getStatus()).thenReturn(status);

    assertAuthenticationFailure(() -> service.authenticate(REQUEST), AuthErrorCode.LOGIN_FAILED);

    verify(passwordEncoder).matches(PASSWORD, PASSWORD_HASH);

    verify(user).getStatus();

    verifyNoMoreInteractions(user);
  }

  @Test
  @DisplayName("メール認証日時が存在しないACTIVE会員を拒否する")
  void rejectsUnverifiedActiveUser() {

    mockCredentialLookup();

    when(passwordEncoder.matches(PASSWORD, PASSWORD_HASH)).thenReturn(true);

    when(credential.getUser()).thenReturn(user);

    when(user.getStatus()).thenReturn(UserStatus.ACTIVE);

    when(user.getEmailVerifiedAt()).thenReturn(null);

    assertAuthenticationFailure(() -> service.authenticate(REQUEST), AuthErrorCode.LOGIN_FAILED);

    verify(passwordEncoder).matches(PASSWORD, PASSWORD_HASH);

    verify(user).getEmailVerifiedAt();
  }

  @Test
  @DisplayName("DB障害を通常の認証失敗として扱わない")
  void handlesDatabaseFailure() {

    when(localCredentialRepository.findByUserEmail(EMAIL))
        .thenThrow(new DataAccessResourceFailureException("Database failure. " + EMAIL));

    assertAuthenticationFailure(
        () -> service.authenticate(REQUEST), AuthErrorCode.LOGIN_OPERATION_FAILED);

    verify(passwordEncoder).encode(anyString());

    verifyNoMoreInteractions(passwordEncoder);

    verifyNoInteractions(credential, user);
  }

  @Test
  @DisplayName("PasswordEncoderの内部障害時は認証に失敗する")
  void handlesPasswordEncoderFailure() {

    mockCredentialLookup();

    when(passwordEncoder.matches(PASSWORD, PASSWORD_HASH))
        .thenThrow(new IllegalArgumentException("Invalid hash. " + PASSWORD_HASH + " " + PASSWORD));

    assertAuthenticationFailure(
        () -> service.authenticate(REQUEST), AuthErrorCode.LOGIN_OPERATION_FAILED);

    verifyNoInteractions(user);
  }

  @Test
  @DisplayName("保存済みPassword Hashがnullの場合は内部エラーとする")
  void rejectsMissingStoredPasswordHash() {

    when(localCredentialRepository.findByUserEmail(EMAIL)).thenReturn(Optional.of(credential));

    when(credential.getPasswordHash()).thenReturn(null);

    assertAuthenticationFailure(
        () -> service.authenticate(REQUEST), AuthErrorCode.LOGIN_OPERATION_FAILED);

    verify(passwordEncoder).encode(anyString());

    verifyNoMoreInteractions(passwordEncoder);

    verifyNoInteractions(user);
  }

  private void mockCredentialLookup() {

    when(localCredentialRepository.findByUserEmail(EMAIL)).thenReturn(Optional.of(credential));

    when(credential.getPasswordHash()).thenReturn(PASSWORD_HASH);
  }

  private static void assertAuthenticationFailure(
      ThrowingCallable action, AuthErrorCode expectedErrorCode) {

    assertThatThrownBy(action)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(expectedErrorCode);

              assertThat(exception.getMessage())
                  .isEqualTo(expectedErrorCode.getMessage())
                  .doesNotContain(EMAIL, PASSWORD, PASSWORD_HASH, DUMMY_HASH);

              assertThat(exception.getCause()).isNull();

              assertThat(exception.toString())
                  .doesNotContain(EMAIL, PASSWORD, PASSWORD_HASH, DUMMY_HASH);
            });
  }
}
