package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.error.InitialVerificationCodeUnavailableException;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@DisplayName("初回メール認証コード発行トランザクションテスト")
class InitialEmailVerificationTransactionServiceTest {

  private static final long USER_ID = 42L;

  private static final String EMAIL = "user@example.com";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String CODE = "012345";

  @Mock private UserRepository userRepository;

  @Mock private EmailVerificationService emailVerificationService;

  @InjectMocks
  private InitialEmailVerificationTransactionService initialEmailVerificationTransactionService;

  @Test
  @DisplayName("PENDING会員に対して初回認証コードを発行する")
  void issuesCodeForPendingUser() {

    User user = createUser(USER_ID, UserStatus.PENDING);

    when(userRepository.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));

    when(emailVerificationService.issueCode(USER_ID)).thenReturn(CODE);

    String result =
        initialEmailVerificationTransactionService.issueCode(USER_ID, "  USER@EXAMPLE.COM  ");

    assertThat(result).isEqualTo(CODE);

    InOrder order = inOrder(userRepository, emailVerificationService);

    order.verify(userRepository).findByEmailForUpdate(EMAIL);

    order.verify(emailVerificationService).issueCode(USER_ID);

    order.verifyNoMoreInteractions();
  }

  @Test
  @DisplayName("存在しない会員には認証コードを発行しない")
  void rejectsUnknownUser() {

    when(userRepository.findByEmailForUpdate(EMAIL)).thenReturn(Optional.empty());

    assertIssuanceRejected();

    verifyNoInteractions(emailVerificationService);
  }

  @ParameterizedTest
  @EnumSource(
      value = UserStatus.class,
      names = {"ACTIVE", "SUSPENDED"})
  @DisplayName("PENDING以外の会員には認証コードを発行しない")
  void rejectsNonPendingUser(UserStatus status) {

    User user = createUser(USER_ID, status);

    when(userRepository.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));

    assertIssuanceRejected();

    verifyNoInteractions(emailVerificationService);
  }

  @Test
  @DisplayName("会員IDが一致しない場合は認証コードを発行しない")
  void rejectsMismatchedUserId() {

    User user = createUser(USER_ID + 1, UserStatus.PENDING);

    when(userRepository.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));

    assertIssuanceRejected();

    verifyNoInteractions(emailVerificationService);
  }

  @Test
  @DisplayName("初回認証コード発行の例外をそのまま送出する")
  void propagatesIssuanceFailure() {

    User user = createUser(USER_ID, UserStatus.PENDING);

    when(userRepository.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));

    InitialVerificationCodeUnavailableException failure =
        new InitialVerificationCodeUnavailableException();

    when(emailVerificationService.issueCode(USER_ID)).thenThrow(failure);

    assertThatThrownBy(() -> initialEmailVerificationTransactionService.issueCode(USER_ID, EMAIL))
        .isSameAs(failure);
  }

  private User createUser(long userId, UserStatus status) {

    User user = User.createPending(EMAIL, DISPLAY_NAME);

    ReflectionTestUtils.setField(user, "id", userId);

    ReflectionTestUtils.setField(user, "status", status);

    return user;
  }

  private void assertIssuanceRejected() {

    assertThatThrownBy(() -> initialEmailVerificationTransactionService.issueCode(USER_ID, EMAIL))
        .isInstanceOf(InitialVerificationCodeUnavailableException.class);
  }
}
