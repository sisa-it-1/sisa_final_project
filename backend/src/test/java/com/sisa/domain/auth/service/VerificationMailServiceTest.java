package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.sisa.global.error.BusinessException;
import com.sisa.global.mail.error.MailErrorCode;
import com.sisa.global.mail.service.MailService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("メール認証コード通知サービス単体テスト")
class VerificationMailServiceTest {

  private static final String EMAIL = "user@example.com";

  private static final String SUBJECT = "【Tsunagu-Work】メールアドレス認証コード";

  @Mock private MailService mailService;

  @InjectMocks private VerificationMailService verificationMailService;

  @ParameterizedTest
  @ValueSource(strings = {"123456", "012345"})
  @DisplayName("有効な6桁の認証コードをメールで通知する")
  void sendsVerificationCode(String code) {

    verificationMailService.sendVerificationCode(EMAIL, code);

    ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);

    verify(mailService).sendTextMail(eq(EMAIL), eq(SUBJECT), bodyCaptor.capture());

    String body = bodyCaptor.getValue();

    assertThat(body)
        .contains("Tsunagu-Work")
        .contains("認証コード：" + code)
        .contains("有効期限：発行から5分間")
        .contains("認証コードは第三者に共有しないでください。")
        .contains("このメールにお心当たりがない場合は")
        .contains("本メールは自動送信されています。");
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"12345", "1234567", "12a456", "１２３４５６", "123456 "})
  @DisplayName("不正な認証コードの場合はメールを送信しない")
  void rejectsInvalidVerificationCode(String code) {

    assertThatThrownBy(() -> verificationMailService.sendVerificationCode(EMAIL, code))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Verification code must contain exactly six digits.");

    verifyNoInteractions(mailService);
  }

  @Test
  @DisplayName("メール送信失敗時の例外を呼び出し元に伝播する")
  void propagatesMailSendFailure() {

    BusinessException failure = new BusinessException(MailErrorCode.MAIL_SEND_FAILED);

    doThrow(failure).when(mailService).sendTextMail(eq(EMAIL), eq(SUBJECT), anyString());

    assertThatThrownBy(() -> verificationMailService.sendVerificationCode(EMAIL, "123456"))
        .isSameAs(failure);
  }
}
