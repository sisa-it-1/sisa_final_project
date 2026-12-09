package com.sisa.global.mail.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.service.VerificationMailService;
import com.sisa.global.mail.config.MailProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@DisplayName("メール送信サービスSMTP統合テスト")
class MailServiceIntegrationTest {

  private static final String MAILPIT_IMAGE = "ghcr.io/axllent/mailpit:v1.33.1";

  private static final int SMTP_PORT = 1025;
  private static final int HTTP_PORT = 8025;

  private static final String FROM = "no-reply@example.com";
  private static final String TO = "integration-test@example.com";
  private static final String CODE = "012345";

  @Test
  @DisplayName("実際のSMTP通信で日本語の認証メールを送受信できる")
  void sendsAndReceivesVerificationMail() throws Exception {

    try (GenericContainer<?> mailpit =
            new GenericContainer<>(DockerImageName.parse(MAILPIT_IMAGE))
                .withExposedPorts(SMTP_PORT, HTTP_PORT)
                .waitingFor(Wait.forHttp("/readyz").forPort(HTTP_PORT).forStatusCode(200))
                .withStartupTimeout(Duration.ofSeconds(60));
        HttpClient httpClient =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {

      mailpit.start();

      JavaMailSenderImpl javaMailSender = createMailSender(mailpit);

      MailService mailService = new MailService(javaMailSender, new MailProperties(FROM));

      VerificationMailService verificationMailService = new VerificationMailService(mailService);

      verificationMailService.sendVerificationCode(TO, CODE);

      List<String> messageIds = awaitReceivedMessages(httpClient, mailpit);

      assertThat(messageIds).hasSize(1);

      String messageId = messageIds.getFirst();

      String messageJson = getMailpitResponse(httpClient, mailpit, "/api/v1/message/" + messageId);

      String from = JsonPath.read(messageJson, "$.From.Address");

      List<String> recipients = JsonPath.read(messageJson, "$.To[*].Address");

      String subject = JsonPath.read(messageJson, "$.Subject");

      String body = JsonPath.read(messageJson, "$.Text");

      assertThat(from).isEqualTo(FROM);

      assertThat(recipients).containsExactly(TO);

      assertThat(subject).isEqualTo("【Tsunagu-Work】メールアドレス認証コード");

      assertThat(body)
          .contains("Tsunagu-Work")
          .contains("認証コード：" + CODE)
          .contains("有効期限：発行から5分間")
          .contains("認証コードは第三者に共有しないでください。");
    }
  }

  private JavaMailSenderImpl createMailSender(GenericContainer<?> mailpit) {

    JavaMailSenderImpl mailSender = new JavaMailSenderImpl();

    mailSender.setHost(mailpit.getHost());
    mailSender.setPort(mailpit.getMappedPort(SMTP_PORT));
    mailSender.setProtocol("smtp");
    mailSender.setDefaultEncoding(StandardCharsets.UTF_8.name());

    Properties properties = mailSender.getJavaMailProperties();

    properties.setProperty("mail.smtp.auth", "false");
    properties.setProperty("mail.smtp.starttls.enable", "false");
    properties.setProperty("mail.smtp.ssl.enable", "false");

    properties.setProperty("mail.smtp.connectiontimeout", "5000");

    properties.setProperty("mail.smtp.timeout", "5000");

    properties.setProperty("mail.smtp.writetimeout", "5000");

    properties.setProperty("mail.debug", "false");

    return mailSender;
  }

  private List<String> awaitReceivedMessages(HttpClient httpClient, GenericContainer<?> mailpit)
      throws Exception {

    long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();

    while (System.nanoTime() < deadline) {

      String response = getMailpitResponse(httpClient, mailpit, "/api/v1/messages");

      List<String> messageIds = JsonPath.read(response, "$.messages[*].ID");

      if (!messageIds.isEmpty()) {
        return messageIds;
      }

      Thread.sleep(200);
    }

    throw new AssertionError("No email was received by Mailpit.");
  }

  private String getMailpitResponse(HttpClient httpClient, GenericContainer<?> mailpit, String path)
      throws Exception {

    URI uri =
        new URI(
            "http", null, mailpit.getHost(), mailpit.getMappedPort(HTTP_PORT), path, null, null);

    HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).GET().build();

    HttpResponse<String> response =
        httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

    assertThat(response.statusCode()).isEqualTo(200);

    return response.body();
  }
}
