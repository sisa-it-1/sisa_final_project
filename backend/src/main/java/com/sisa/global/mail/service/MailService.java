package com.sisa.global.mail.service;

import com.sisa.global.error.BusinessException;
import com.sisa.global.mail.config.MailProperties;
import com.sisa.global.mail.error.MailErrorCode;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class MailService {

  private final JavaMailSender javaMailSender;
  private final MailProperties mailProperties;

  public void sendTextMail(String to, String subject, String body) {

    try {
      MimeMessage message = javaMailSender.createMimeMessage();

      MimeMessageHelper helper =
          new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());

      helper.setValidateAddresses(true);
      helper.setFrom(mailProperties.from());
      helper.setTo(to);
      helper.setSubject(subject);
      helper.setText(body, false);

      javaMailSender.send(message);

      log.debug("Email sent successfully.");

    } catch (MessagingException | MailException exception) {

      log.warn("Email sending failed. Exception type: {}", exception.getClass().getSimpleName());

      throw new BusinessException(MailErrorCode.MAIL_SEND_FAILED);
    }
  }
}
