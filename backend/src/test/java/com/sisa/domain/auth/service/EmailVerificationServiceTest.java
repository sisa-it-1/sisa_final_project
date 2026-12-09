package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.repository.EmailVerificationRepository;
import com.sisa.domain.auth.verification.VerificationCodeGenerator;
import com.sisa.domain.auth.verification.VerificationCodeHasher;
import com.sisa.domain.auth.verification.VerificationResult;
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
  @DisplayName("既存の認証コードと一致した場合は新しいコードを生成する")
  void retriesWhenGeneratedCodeAlreadyExists() {
    when(codeGenerator.generate()).thenReturn(CODE, ANOTHER_CODE);

    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    when(codeHasher.hash(USER_ID, ANOTHER_CODE)).thenReturn(ANOTHER_CODE_HASH);

    when(verificationRepository.save(USER_ID, CODE_HASH)).thenReturn(false);

    when(verificationRepository.save(USER_ID, ANOTHER_CODE_HASH)).thenReturn(true);

    String result = verificationService.issueCode(USER_ID);

    assertThat(result).isEqualTo(ANOTHER_CODE);

    InOrder ordered = inOrder(codeGenerator, codeHasher, verificationRepository);

    ordered.verify(codeGenerator).generate();
    ordered.verify(codeHasher).hash(USER_ID, CODE);
    ordered.verify(verificationRepository).save(USER_ID, CODE_HASH);

    ordered.verify(codeGenerator).generate();
    ordered.verify(codeHasher).hash(USER_ID, ANOTHER_CODE);
    ordered.verify(verificationRepository).save(USER_ID, ANOTHER_CODE_HASH);
  }

  @Test
  @DisplayName("認証コードの生成試行回数が上限に達した場合は例外を発生させる")
  void rejectsWhenGenerationAttemptsAreExhausted() {
    when(codeGenerator.generate()).thenReturn(CODE);

    when(codeHasher.hash(USER_ID, CODE)).thenReturn(CODE_HASH);

    when(verificationRepository.save(USER_ID, CODE_HASH)).thenReturn(false);

    assertThatThrownBy(() -> verificationService.issueCode(USER_ID))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Failed to generate a new email verification code");

    verify(codeGenerator, times(5)).generate();

    verify(codeHasher, times(5)).hash(USER_ID, CODE);

    verify(verificationRepository, times(5)).save(USER_ID, CODE_HASH);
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
