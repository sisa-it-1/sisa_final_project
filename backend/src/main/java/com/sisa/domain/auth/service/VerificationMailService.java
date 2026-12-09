package com.sisa.domain.auth.service;

import com.sisa.global.mail.service.MailService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class VerificationMailService {

  private static final String SUBJECT = "【Tsunagu-Work】メールアドレス認証コード";

  private static final String BODY_TEMPLATE =
      """
      Tsunagu-Workをご利用いただき、ありがとうございます。

      メールアドレスの認証を完了するため、
      以下の認証コードを入力してください。

      認証コード：%s

      有効期限：発行から5分間

      認証コードは第三者に共有しないでください。

      このメールにお心当たりがない場合は、
      本メールを破棄してください。

      ※ 本メールは自動送信されています。
      本メールへの返信はできません。

      Tsunagu-Work
      """;

  private final MailService mailService;

  public void sendVerificationCode(String email, String code) {

    if (code == null || !code.matches("[0-9]{6}")) {
      throw new IllegalArgumentException("Verification code must contain exactly six digits.");
    }

    String body = BODY_TEMPLATE.formatted(code);

    mailService.sendTextMail(email, SUBJECT, body);
  }
}
