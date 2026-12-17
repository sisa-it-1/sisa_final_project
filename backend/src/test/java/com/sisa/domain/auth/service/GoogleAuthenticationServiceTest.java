package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.google.GoogleIdTokenVerifier;
import com.sisa.domain.auth.google.GoogleIdentity;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;

@DisplayName("Google会員認証Service単体テスト")
class GoogleAuthenticationServiceTest {

  private static final String CREDENTIAL = "mock.google.id-token";

  private static final String CHALLENGE_ID = "A".repeat(43);

  private static final String NONCE = "B".repeat(42) + "A";

  private static final GoogleIdentity IDENTITY =
      new GoogleIdentity("google-subject-001", "google-user@gmail.com", "Googleユーザー", NONCE);

  private static final AuthenticatedUser AUTHENTICATED_USER =
      new AuthenticatedUser(100L, "google-user@gmail.com", "Googleユーザー", UserStatus.ACTIVE);

  private GoogleIdTokenVerifier googleIdTokenVerifier;

  private GoogleChallengeService googleChallengeService;

  private GoogleAuthenticationTransactionService googleAuthenticationTransactionService;

  private GoogleAuthenticationService service;

  @BeforeEach
  void setUp() {

    googleIdTokenVerifier = mock(GoogleIdTokenVerifier.class);

    googleChallengeService = mock(GoogleChallengeService.class);

    googleAuthenticationTransactionService = mock(GoogleAuthenticationTransactionService.class);

    service =
        new GoogleAuthenticationService(
            googleIdTokenVerifier, googleChallengeService, googleAuthenticationTransactionService);
  }

  @Test
  @DisplayName("ID Token検証・Challenge消費・DB会員認証を順番に実行する")
  void authenticatesInCorrectOrder() {

    prepareVerifiedIdentity();

    when(googleAuthenticationTransactionService.authenticate(IDENTITY))
        .thenReturn(AUTHENTICATED_USER);

    AuthenticatedUser result = service.authenticate(CREDENTIAL, CHALLENGE_ID);

    assertThat(result).isSameAs(AUTHENTICATED_USER);

    InOrder order =
        inOrder(
            googleIdTokenVerifier, googleChallengeService, googleAuthenticationTransactionService);

    order.verify(googleIdTokenVerifier).verify(CREDENTIAL);

    order.verify(googleChallengeService).consume(CHALLENGE_ID, NONCE);

    order.verify(googleAuthenticationTransactionService).authenticate(IDENTITY);

    verifyNoMoreInteractions(
        googleIdTokenVerifier, googleChallengeService, googleAuthenticationTransactionService);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {
        "GOOGLE_AUTH_DISABLED",
        "GOOGLE_ID_TOKEN_INVALID",
        "GOOGLE_AUTH_UNAVAILABLE",
        "GOOGLE_AUTH_OPERATION_FAILED"
      })
  @DisplayName("ID Token検証失敗時はChallenge消費とDB会員認証を行わない")
  void stopsWhenTokenVerificationFails(AuthErrorCode errorCode) {

    BusinessException failure = new BusinessException(errorCode);

    when(googleIdTokenVerifier.verify(CREDENTIAL)).thenThrow(failure);

    assertThatThrownBy(() -> service.authenticate(CREDENTIAL, CHALLENGE_ID)).isSameAs(failure);

    verify(googleIdTokenVerifier).verify(CREDENTIAL);

    verifyNoMoreInteractions(googleIdTokenVerifier);

    verifyNoInteractions(googleChallengeService, googleAuthenticationTransactionService);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {
        "GOOGLE_AUTH_DISABLED",
        "GOOGLE_CHALLENGE_INVALID",
        "GOOGLE_AUTH_UNAVAILABLE",
        "GOOGLE_AUTH_OPERATION_FAILED"
      })
  @DisplayName("Challenge検証失敗時はDB会員認証を行わない")
  void stopsWhenChallengeConsumptionFails(AuthErrorCode errorCode) {

    prepareVerifiedIdentity();

    BusinessException failure = new BusinessException(errorCode);

    doThrow(failure).when(googleChallengeService).consume(CHALLENGE_ID, NONCE);

    assertThatThrownBy(() -> service.authenticate(CREDENTIAL, CHALLENGE_ID)).isSameAs(failure);

    InOrder order = inOrder(googleIdTokenVerifier, googleChallengeService);

    order.verify(googleIdTokenVerifier).verify(CREDENTIAL);

    order.verify(googleChallengeService).consume(CHALLENGE_ID, NONCE);

    verifyNoMoreInteractions(googleIdTokenVerifier, googleChallengeService);

    verifyNoInteractions(googleAuthenticationTransactionService);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {"EMAIL_ALREADY_EXISTS", "GOOGLE_LOGIN_FAILED", "GOOGLE_ACCOUNT_CONFLICT"})
  @DisplayName("DB会員認証の業務エラーを維持し再試行しない")
  void preservesAccountAuthenticationErrors(AuthErrorCode errorCode) {

    prepareVerifiedIdentity();

    BusinessException failure = new BusinessException(errorCode);

    when(googleAuthenticationTransactionService.authenticate(IDENTITY)).thenThrow(failure);

    assertThatThrownBy(() -> service.authenticate(CREDENTIAL, CHALLENGE_ID)).isSameAs(failure);

    verifyAuthenticationOrder();
  }

  @Test
  @DisplayName("予期しないID Token検証障害を内部エラーに変換する")
  void handlesUnexpectedVerifierFailure() {

    IllegalStateException failure =
        new IllegalStateException("Simulated token verification failure.");

    when(googleIdTokenVerifier.verify(CREDENTIAL)).thenThrow(failure);

    assertOperationFailure();

    verify(googleIdTokenVerifier).verify(CREDENTIAL);

    verifyNoMoreInteractions(googleIdTokenVerifier);

    verifyNoInteractions(googleChallengeService, googleAuthenticationTransactionService);
  }

  @Test
  @DisplayName("予期しないChallenge処理障害を内部エラーに変換する")
  void handlesUnexpectedChallengeFailure() {

    prepareVerifiedIdentity();

    IllegalStateException failure =
        new IllegalStateException("Simulated challenge processing failure.");

    doThrow(failure).when(googleChallengeService).consume(CHALLENGE_ID, NONCE);

    assertOperationFailure();

    verify(googleIdTokenVerifier).verify(CREDENTIAL);

    verify(googleChallengeService).consume(CHALLENGE_ID, NONCE);

    verifyNoMoreInteractions(googleIdTokenVerifier, googleChallengeService);

    verifyNoInteractions(googleAuthenticationTransactionService);
  }

  @Test
  @DisplayName("予期しないDB障害を内部エラーに変換し再試行しない")
  void handlesUnexpectedDatabaseFailure() {

    prepareVerifiedIdentity();

    IllegalStateException failure = new IllegalStateException("Simulated database failure.");

    when(googleAuthenticationTransactionService.authenticate(IDENTITY)).thenThrow(failure);

    assertOperationFailure();

    verifyAuthenticationOrder();
  }

  @Test
  @DisplayName("検証済みIdentityがnullの場合は認証を継続しない")
  void rejectsNullIdentity() {

    when(googleIdTokenVerifier.verify(CREDENTIAL)).thenReturn(null);

    assertOperationFailure();

    verify(googleIdTokenVerifier).verify(CREDENTIAL);

    verifyNoMoreInteractions(googleIdTokenVerifier);

    verifyNoInteractions(googleChallengeService, googleAuthenticationTransactionService);
  }

  @Test
  @DisplayName("DB会員認証結果がnullの場合は認証成功として扱わない")
  void rejectsNullAuthenticatedUser() {

    prepareVerifiedIdentity();

    when(googleAuthenticationTransactionService.authenticate(IDENTITY)).thenReturn(null);

    assertOperationFailure();

    verifyAuthenticationOrder();
  }

  private void prepareVerifiedIdentity() {

    when(googleIdTokenVerifier.verify(CREDENTIAL)).thenReturn(IDENTITY);
  }

  private void verifyAuthenticationOrder() {

    InOrder order =
        inOrder(
            googleIdTokenVerifier, googleChallengeService, googleAuthenticationTransactionService);

    order.verify(googleIdTokenVerifier).verify(CREDENTIAL);

    order.verify(googleChallengeService).consume(CHALLENGE_ID, NONCE);

    order.verify(googleAuthenticationTransactionService).authenticate(IDENTITY);

    verifyNoMoreInteractions(
        googleIdTokenVerifier, googleChallengeService, googleAuthenticationTransactionService);
  }

  private void assertOperationFailure() {

    assertThatThrownBy(() -> service.authenticate(CREDENTIAL, CHALLENGE_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode())
                  .isEqualTo(AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED);

              assertThat(exception.getCause()).isNull();

              assertThat(exception.toString())
                  .doesNotContain(
                      CREDENTIAL, CHALLENGE_ID, NONCE, IDENTITY.subject(), IDENTITY.email());
            });
  }
}
