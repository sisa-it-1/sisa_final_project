package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.InitialVerificationCodeUnavailableException;
import com.sisa.domain.auth.repository.EmailVerificationRepository;
import com.sisa.domain.auth.verification.VerificationCodeGenerator;
import com.sisa.domain.auth.verification.VerificationCodeHasher;
import com.sisa.domain.auth.verification.VerificationResendResult;
import com.sisa.domain.auth.verification.VerificationResult;
import com.sisa.global.error.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;

@ExtendWith(MockitoExtension.class)
@DisplayName("メール認証サービス単体テスト")
class EmailVerificationServiceTest {

  private static final long USER_ID = 42L;

  private static final String CODE = "012345";
  private static final String ANOTHER_CODE = "654321";

  private static final String CODE_HASH = "a".repeat(64);
  private static final String ANOTHER_CODE_HASH = "b".repeat(64);

  @Mock private VerificationCodeGenerator codeGenerator;

  @Mock private VerificationCodeHasher codeHasher;

  @Mock private EmailVerificationRepository verificationRepository;

  @InjectMocks private EmailVerificationService verificationService;

  @Test
  @DisplayName("認証コードを生成しHMACに変換して保存できる")
  void issuesVerificationCode() {
    when(codeGenerator.generate()).thenReturn(CODE);

    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    when(verificationRepository.save(USER_ID, CODE_HASH)).thenReturn(true);

    String result = verificationService.issueCode(USER_ID);

    assertThat(result).isEqualTo(CODE);

    InOrder ordered = inOrder(codeGenerator, codeHasher, verificationRepository);

    ordered.verify(codeGenerator).generate();
    ordered.verify(codeHasher).hash(USER_ID, CODE);
    ordered.verify(verificationRepository).save(USER_ID, CODE_HASH);
  }

  @Test
  @DisplayName("初回発行が拒否された場合は認証コードを再生成しない")
  void doesNotRetryWhenInitialIssuanceIsRejected() {

    when(codeGenerator.generate()).thenReturn(CODE);

    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    when(verificationRepository.save(USER_ID, CODE_HASH)).thenReturn(false);

    assertThatThrownBy(() -> verificationService.issueCode(USER_ID))
        .isInstanceOf(InitialVerificationCodeUnavailableException.class);

    verify(codeGenerator, times(1)).generate();

    verify(codeHasher, times(1)).hash(USER_ID, CODE);

    verify(verificationRepository, times(1)).save(USER_ID, CODE_HASH);
  }

  @Test
  @DisplayName("新しい認証コードを正常に再発行できる")
  void resendsVerificationCode() {

    when(codeGenerator.generate()).thenReturn(CODE);

    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    when(verificationRepository.resend(USER_ID, CODE_HASH))
        .thenReturn(VerificationResendResult.SUCCESS);

    String result = verificationService.resendCode(USER_ID);

    assertThat(result).isEqualTo(CODE);

    InOrder ordered = inOrder(codeGenerator, codeHasher, verificationRepository);

    ordered.verify(codeGenerator).generate();

    ordered.verify(codeHasher).hash(USER_ID, CODE);

    ordered.verify(verificationRepository).resend(USER_ID, CODE_HASH);

    ordered.verifyNoMoreInteractions();
  }

  @Test
  @DisplayName("認証コードの再生成回数が上限に達した場合は例外を発生させる")
  void rejectsWhenResendGenerationAttemptsAreExhausted() {

    when(codeGenerator.generate()).thenReturn(CODE);

    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    when(verificationRepository.resend(USER_ID, CODE_HASH))
        .thenReturn(VerificationResendResult.DUPLICATE_CODE);

    assertThatThrownBy(() -> verificationService.resendCode(USER_ID))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Failed to generate a new email verification code");

    verify(codeGenerator, times(5)).generate();

    verify(codeHasher, times(5)).hash(USER_ID, CODE);

    verify(verificationRepository, times(5)).resend(USER_ID, CODE_HASH);
  }

  @Test
  @DisplayName("再発行間隔の制限中はビジネス例外を発生させる")
  void rejectsResendDuringCooldown() {

    when(codeGenerator.generate()).thenReturn(CODE);

    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    when(verificationRepository.resend(USER_ID, CODE_HASH))
        .thenReturn(VerificationResendResult.COOLDOWN);

    assertThatThrownBy(() -> verificationService.resendCode(USER_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.VERIFICATION_RESEND_COOLDOWN));

    verify(codeGenerator, times(1)).generate();

    verify(verificationRepository, times(1)).resend(USER_ID, CODE_HASH);
  }

  @Test
  @DisplayName("最大再発行回数に達した場合はビジネス例外を発生させる")
  void rejectsResendWhenLimitIsExceeded() {

    when(codeGenerator.generate()).thenReturn(CODE);

    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    when(verificationRepository.resend(USER_ID, CODE_HASH))
        .thenReturn(VerificationResendResult.LIMIT_EXCEEDED);

    assertThatThrownBy(() -> verificationService.resendCode(USER_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.VERIFICATION_RESEND_LIMIT_EXCEEDED));

    verify(codeGenerator, times(1)).generate();

    verify(verificationRepository, times(1)).resend(USER_ID, CODE_HASH);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L})
  @DisplayName("不正なユーザーIDでは認証コードを再発行できない")
  void rejectsResendForInvalidUserId(long userId) {

    assertThatThrownBy(() -> verificationService.resendCode(userId))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("User ID must be positive");

    verifyNoInteractions(codeGenerator, codeHasher, verificationRepository);
  }

  @Test
  @DisplayName("Redis接続障害時は再発行処理を中止する")
  void rejectsResendWhenRedisConnectionFails() {

    when(codeGenerator.generate()).thenReturn(CODE);

    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    when(verificationRepository.resend(USER_ID, CODE_HASH))
        .thenThrow(new RedisConnectionFailureException("Redis connection failed."));

    assertThatThrownBy(() -> verificationService.resendCode(USER_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.VERIFICATION_UNAVAILABLE));

    verify(codeGenerator, times(1)).generate();

    verify(verificationRepository, times(1)).resend(USER_ID, CODE_HASH);
  }

  @Test
  @DisplayName("Redisタイムアウト時は認証コードを返さない")
  void rejectsResendWhenRedisTimesOut() {

    when(codeGenerator.generate()).thenReturn(CODE);

    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    when(verificationRepository.resend(USER_ID, CODE_HASH))
        .thenThrow(new QueryTimeoutException("Redis command timed out."));

    assertThatThrownBy(() -> verificationService.resendCode(USER_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.VERIFICATION_UNAVAILABLE));

    verify(codeGenerator, times(1)).generate();

    verify(verificationRepository, times(1)).resend(USER_ID, CODE_HASH);
  }

  @Test
  @DisplayName("予期しない再発行処理の例外をそのまま送出する")
  void propagatesUnexpectedResendFailure() {

    when(codeGenerator.generate()).thenReturn(CODE);

    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    IllegalStateException failure =
        new IllegalStateException("Unexpected verification resend failure.");

    when(verificationRepository.resend(USER_ID, CODE_HASH)).thenThrow(failure);

    assertThatThrownBy(() -> verificationService.resendCode(USER_ID)).isSameAs(failure);

    verify(codeGenerator, times(1)).generate();

    verify(verificationRepository, times(1)).resend(USER_ID, CODE_HASH);
  }

  @ParameterizedTest
  @EnumSource(VerificationResult.class)
  @DisplayName("認証コードの検証結果を正しく返す")
  void returnsVerificationResult(VerificationResult expectedResult) {
    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    when(verificationRepository.verify(USER_ID, CODE_HASH)).thenReturn(expectedResult);

    VerificationResult result = verificationService.verifyCode(USER_ID, CODE);

    assertThat(result).isEqualTo(expectedResult);

    verify(codeHasher).hash(USER_ID, CODE);

    verify(verificationRepository).verify(USER_ID, CODE_HASH);

    verifyNoInteractions(codeGenerator);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L})
  @DisplayName("不正なユーザーIDで認証コードを発行できない")
  void rejectsIssuingCodeForInvalidUserId(long userId) {
    assertThatThrownBy(() -> verificationService.issueCode(userId))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("User ID must be positive");

    verifyNoInteractions(codeGenerator, codeHasher, verificationRepository);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L})
  @DisplayName("不正なユーザーIDで認証コードを検証できない")
  void rejectsVerifyingCodeForInvalidUserId(long userId) {
    assertThatThrownBy(() -> verificationService.verifyCode(userId, CODE))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("User ID must be positive");

    verifyNoInteractions(codeGenerator, codeHasher, verificationRepository);
  }

  @Test
  @DisplayName("不正な形式の認証コードはRedisで検証されない")
  void rejectsInvalidCodeBeforeAccessingRedis() {
    String invalidCode = "12345";

    when(codeHasher.hash(USER_ID, invalidCode))
        .thenThrow(
            new IllegalArgumentException("Verification code must contain exactly six digits."));

    assertThatThrownBy(() -> verificationService.verifyCode(USER_ID, invalidCode))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("exactly six digits");

    verifyNoInteractions(codeGenerator, verificationRepository);
  }

  @Test
  @DisplayName("認証コードの保存に失敗した場合はコードを返さない")
  void propagatesRepositoryFailure() {
    when(codeGenerator.generate()).thenReturn(CODE);

    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    IllegalStateException failure = new IllegalStateException("Redis operation failed");

    when(verificationRepository.save(USER_ID, CODE_HASH)).thenThrow(failure);

    assertThatThrownBy(() -> verificationService.issueCode(USER_ID)).isSameAs(failure);

    verify(codeGenerator).generate();

    verify(verificationRepository).save(USER_ID, CODE_HASH);
  }
}
