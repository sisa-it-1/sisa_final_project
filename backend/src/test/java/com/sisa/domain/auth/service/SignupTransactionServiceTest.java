package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.response.SignupResponse;
import com.sisa.domain.auth.entity.LocalCredential;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.LocalCredentialRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@DisplayName("会員登録トランザクションサービス単体テスト")
class SignupTransactionServiceTest {

  private static final String EMAIL = "user@example.com";
  private static final String RAW_PASSWORD = " TestPassword123! ";
  private static final String PASSWORD_HASH = "{bcrypt}test-hash";
  private static final String DISPLAY_NAME = "テストユーザー";
  private static final Long USER_ID = 1L;

  @Mock private UserRepository userRepository;

  @Mock private LocalCredentialRepository localCredentialRepository;

  @Mock private PasswordEncoder passwordEncoder;

  @InjectMocks private SignupTransactionService signupTransactionService;

  @Test
  @DisplayName("正常な入力値で会員登録が成功する")
  void signupSuccessfully() {
    SignupRequest request = new SignupRequest("  USER@EXAMPLE.COM  ", RAW_PASSWORD, "  テストユーザー  ");

    when(userRepository.existsByEmail(EMAIL)).thenReturn(false);

    when(passwordEncoder.encode(RAW_PASSWORD)).thenReturn(PASSWORD_HASH);

    mockSuccessfulUserSave();

    SignupResponse response = signupTransactionService.signup(request);

    ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);

    verify(userRepository).saveAndFlush(userCaptor.capture());

    User savedUser = userCaptor.getValue();

    assertThat(savedUser.getId()).isEqualTo(USER_ID);
    assertThat(savedUser.getEmail()).isEqualTo(EMAIL);

    assertThat(savedUser.getDisplayName()).isEqualTo(DISPLAY_NAME);

    assertThat(savedUser.getStatus()).isEqualTo(UserStatus.PENDING);

    assertThat(savedUser.getEmailVerifiedAt()).isNull();

    ArgumentCaptor<LocalCredential> credentialCaptor =
        ArgumentCaptor.forClass(LocalCredential.class);

    verify(localCredentialRepository).saveAndFlush(credentialCaptor.capture());

    LocalCredential credential = credentialCaptor.getValue();

    assertThat(credential.getUser()).isSameAs(savedUser);

    assertThat(credential.getPasswordHash()).isEqualTo(PASSWORD_HASH).isNotEqualTo(RAW_PASSWORD);

    verify(passwordEncoder).encode(RAW_PASSWORD);

    assertThat(response.userId()).isEqualTo(USER_ID);
    assertThat(response.email()).isEqualTo(EMAIL);

    assertThat(response.displayName()).isEqualTo(DISPLAY_NAME);

    assertThat(response.status()).isEqualTo(UserStatus.PENDING);
  }

  @Test
  @DisplayName("既に登録されているメールアドレスでは登録できない")
  void rejectsExistingEmail() {
    SignupRequest request = createSignupRequest();

    when(userRepository.existsByEmail(EMAIL)).thenReturn(true);

    assertDuplicateEmailException(request);

    verify(userRepository, never()).saveAndFlush(any(User.class));

    verifyNoInteractions(passwordEncoder, localCredentialRepository);
  }

  @Test
  @DisplayName("メールアドレスの一意制約違反を会員重複エラーに変換する")
  void translatesDuplicateEmailConstraint() {
    mockUserSaveFailure(databaseViolation(1062, "uk_users_email"));

    assertDuplicateEmailException(createSignupRequest());

    verifyNoInteractions(localCredentialRepository);
  }

  @Test
  @DisplayName("テーブル名を含む一意制約名にも対応する")
  void translatesQualifiedDuplicateEmailConstraint() {
    mockUserSaveFailure(databaseViolation(1062, "users.uk_users_email"));

    assertDuplicateEmailException(createSignupRequest());

    verifyNoInteractions(localCredentialRepository);
  }

  @Test
  @DisplayName("別の一意制約違反をメール重複エラーに変換しない")
  void propagatesOtherUniqueConstraintViolation() {
    DataIntegrityViolationException failure = databaseViolation(1062, "other_unique_constraint");

    mockUserSaveFailure(failure);

    assertThatThrownBy(() -> signupTransactionService.signup(createSignupRequest()))
        .isSameAs(failure);

    verifyNoInteractions(localCredentialRepository);
  }

  @Test
  @DisplayName("制約名を取得できない場合は元の例外を送出する")
  void propagatesUnknownConstraintViolation() {
    DataIntegrityViolationException failure = databaseViolation(1062, null);

    mockUserSaveFailure(failure);

    assertThatThrownBy(() -> signupTransactionService.signup(createSignupRequest()))
        .isSameAs(failure);

    verifyNoInteractions(localCredentialRepository);
  }

  @Test
  @DisplayName("重複キー以外のデータベースエラーを変換しない")
  void propagatesNonDuplicateKeyViolation() {
    DataIntegrityViolationException failure = databaseViolation(3819, "uk_users_email");

    mockUserSaveFailure(failure);

    assertThatThrownBy(() -> signupTransactionService.signup(createSignupRequest()))
        .isSameAs(failure);

    verifyNoInteractions(localCredentialRepository);
  }

  @Test
  @DisplayName("認証情報の保存に失敗した場合は例外を送出する")
  void propagatesCredentialSaveFailure() {
    when(userRepository.existsByEmail(EMAIL)).thenReturn(false);

    when(passwordEncoder.encode(RAW_PASSWORD)).thenReturn(PASSWORD_HASH);

    mockSuccessfulUserSave();

    DataIntegrityViolationException failure =
        new DataIntegrityViolationException("Credential persistence failed.");

    when(localCredentialRepository.saveAndFlush(any(LocalCredential.class))).thenThrow(failure);

    assertThatThrownBy(() -> signupTransactionService.signup(createSignupRequest()))
        .isSameAs(failure);

    verify(userRepository).saveAndFlush(any(User.class));

    verify(localCredentialRepository).saveAndFlush(any(LocalCredential.class));
  }

  private SignupRequest createSignupRequest() {
    return new SignupRequest(EMAIL, RAW_PASSWORD, DISPLAY_NAME);
  }

  private void mockSuccessfulUserSave() {
    when(userRepository.saveAndFlush(any(User.class)))
        .thenAnswer(
            invocation -> {
              User user = invocation.getArgument(0);

              ReflectionTestUtils.setField(user, "id", USER_ID);

              return user;
            });
  }

  private void mockUserSaveFailure(DataIntegrityViolationException failure) {

    when(userRepository.existsByEmail(EMAIL)).thenReturn(false);

    when(passwordEncoder.encode(RAW_PASSWORD)).thenReturn(PASSWORD_HASH);

    when(userRepository.saveAndFlush(any(User.class))).thenThrow(failure);
  }

  private DataIntegrityViolationException databaseViolation(int errorCode, String constraintName) {

    ConstraintViolationException violation = mock(ConstraintViolationException.class);

    when(violation.getErrorCode()).thenReturn(errorCode);

    when(violation.getConstraintName()).thenReturn(constraintName);

    return new DataIntegrityViolationException("Database constraint violation.", violation);
  }

  private void assertDuplicateEmailException(SignupRequest request) {

    assertThatThrownBy(() -> signupTransactionService.signup(request))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.EMAIL_ALREADY_EXISTS));
  }
}
