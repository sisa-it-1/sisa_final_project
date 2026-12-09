package com.sisa.global.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sisa.global.error.BusinessException;
import com.sisa.global.mail.config.MailProperties;
import com.sisa.global.mail.error.MailErrorCode;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

@ExtendWith(MockitoExtension.class)
@DisplayName("共通メール送信サービス単体テスト")
class MailServiceTest {

  private static final String FROM = "no-reply@example.com";
  private static final String TO = "user@example.com";

  private static final String SUBJECT = "【Tsunagu-Work】メールアドレス認証コード";

  private static final String BODY = "認証コード：012345\n有効期限：発行から5分間";

  @Mock private JavaMailSender javaMailSender;

  private MailService mailService;

  @BeforeEach
  void setUp() {
    MailProperties mailProperties = new MailProperties(FROM);

    mailService = new MailService(javaMailSender, mailProperties);
  }

  @Test
  @DisplayName("日本語の件名と本文をUTF-8で構成して送信する")
  void sendsTextMailWithUtf8Encoding() throws Exception {
    mockMimeMessageCreation();

    mailService.sendTextMail(TO, SUBJECT, BODY);

    ArgumentCaptor<MimeMessage> messageCaptor = ArgumentCaptor.forClass(MimeMessage.class);

    verify(javaMailSender).send(messageCaptor.capture());

    MimeMessage message = messageCaptor.getValue();

    message.saveChanges();

    ByteArrayOutputStream output = new ByteArrayOutputStream();

    message.writeTo(output);

    MimeMessage parsedMessage =
        new MimeMessage(
            Session.getInstance(new Properties()), new ByteArrayInputStream(output.toByteArray()));

    assertThat(parsedMessage.getFrom()).hasSize(1);

    assertThat(parsedMessage.getFrom()[0].toString()).isEqualTo(FROM);

    assertThat(parsedMessage.getRecipients(Message.RecipientType.TO)).hasSize(1);

    assertThat(parsedMessage.getRecipients(Message.RecipientType.TO)[0].toString()).isEqualTo(TO);

    assertThat(parsedMessage.getSubject()).isEqualTo(SUBJECT);

    assertThat(parsedMessage.isMimeType("text/plain")).isTrue();

    assertThat(parsedMessage.getContentType()).containsIgnoringCase("charset=UTF-8");

    assertThat((String) parsedMessage.getContent()).isEqualToNormalizingNewlines(BODY);
  }

  @Test
  @DisplayName("不正なメールアドレスへの送信を拒否する")
  void rejectsInvalidRecipientAddress() {
    mockMimeMessageCreation();

    assertMailSendFailure("invalid-address", SUBJECT, BODY);

    verify(javaMailSender, never()).send(any(MimeMessage.class));
  }

  @Test
  @DisplayName("SMTP送信失敗を共通メール送信エラーに変換する")
  void translatesMailSendException() {
    mockMimeMessageCreation();

    doThrow(new MailSendException("SMTP send failed."))
        .when(javaMailSender)
        .send(any(MimeMessage.class));

    assertMailSendFailure(TO, SUBJECT, BODY);
  }

  @Test
  @DisplayName("SMTP認証失敗を共通メール送信エラーに変換する")
  void translatesMailAuthenticationException() {
    mockMimeMessageCreation();

    doThrow(new MailAuthenticationException("SMTP authentication failed."))
        .when(javaMailSender)
        .send(any(MimeMessage.class));

    assertMailSendFailure(TO, SUBJECT, BODY);
  }

  @Test
  @DisplayName("MIMEメッセージ生成失敗を共通エラーに変換する")
  void translatesMailMessageCreationFailure() {
    when(javaMailSender.createMimeMessage())
        .thenThrow(new MailParseException("MIME message creation failed."));

    assertMailSendFailure(TO, SUBJECT, BODY);

    verify(javaMailSender, never()).send(any(MimeMessage.class));
  }

  private void mockMimeMessageCreation() {
    MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));

    when(javaMailSender.createMimeMessage()).thenReturn(message);
  }

  private void assertMailSendFailure(String to, String subject, String body) {

    assertThatThrownBy(() -> mailService.sendTextMail(to, subject, body))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(MailErrorCode.MAIL_SEND_FAILED);

              assertThat(exception.getMessage()).isEqualTo("Failed to send the email.");

              assertThat(exception.getCause()).isNull();
            });
  }
}
