package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sisa.domain.auth.config.RefreshTokenProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.RefreshTokenV3Repository;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.global.error.BusinessException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.RedisConnectionFailureException;

@DisplayName("Refresh Tokenサービスセキュリティテスト")
class RefreshTokenServiceSecurityTest {

  private static final String TOKEN_VALUE = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final String TOKEN_HASH = "a".repeat(64);

  private static final String NEXT_TOKEN_VALUE = "B".repeat(42) + "A";

  private static final String NEXT_TOKEN_HASH = "b".repeat(64);

  private static final String SENSITIVE_MESSAGE =
      "Sensitive information: "
          + TOKEN_VALUE
          + " "
          + TOKEN_HASH
          + " "
          + NEXT_TOKEN_VALUE
          + " "
          + NEXT_TOKEN_HASH;

  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-12-13T07:00:00Z"), ZoneOffset.UTC);

  private static final RefreshTokenProperties PROPERTIES =
      new RefreshTokenProperties(Duration.ofDays(7));

  @ParameterizedTest
  @CsvSource({
    "ISSUE, true",
    "ISSUE, false",
    "VERIFY, true",
    "VERIFY, false",
    "REVOKE, true",
    "REVOKE, false",
    "ROTATE, true",
    "ROTATE, false"
  })
  @DisplayName("Token操作失敗時のログや例外に機密情報を含めない")
  void hidesSensitiveInformationOnFailure(String operation, boolean infrastructureFailure) {

    RefreshTokenGenerator generator = mock(RefreshTokenGenerator.class);

    RefreshTokenHasher hasher = mock(RefreshTokenHasher.class);

    RefreshTokenV3Repository repository = mock(RefreshTokenV3Repository.class);

    RefreshTokenService service =
        new RefreshTokenService(PROPERTIES, generator, hasher, repository, CLOCK);

    RuntimeException failure =
        infrastructureFailure
            ? new RedisConnectionFailureException(SENSITIVE_MESSAGE)
            : new IllegalStateException(
                SENSITIVE_MESSAGE, new IllegalArgumentException(SENSITIVE_MESSAGE));

    AuthErrorCode expectedErrorCode =
        infrastructureFailure
            ? AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE
            : AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED;

    Level expectedLevel = infrastructureFailure ? Level.WARN : Level.ERROR;

    when(hasher.hash(TOKEN_VALUE)).thenReturn(TOKEN_HASH);

    ThrowingCallable action =
        switch (operation) {
          case "ISSUE" -> {
            when(generator.generate()).thenReturn(TOKEN_VALUE);

            when(repository.saveInitial(
                    any(RefreshTokenV3FamilyMetadata.class), any(RefreshTokenRecord.class)))
                .thenThrow(failure);

            yield () -> service.issueRefreshToken(1L);
          }

          case "VERIFY" -> {
            when(repository.findActive(TOKEN_HASH, CLOCK.instant())).thenThrow(failure);

            yield () -> service.verifyRefreshToken(TOKEN_VALUE);
          }

          case "REVOKE" -> {
            when(repository.revokeFamily(TOKEN_HASH, CLOCK.instant())).thenThrow(failure);

            yield () -> service.revokeRefreshToken(TOKEN_VALUE);
          }

          case "ROTATE" -> {
            when(generator.generate()).thenReturn(NEXT_TOKEN_VALUE);

            when(hasher.hash(NEXT_TOKEN_VALUE)).thenReturn(NEXT_TOKEN_HASH);

            when(repository.rotate(TOKEN_HASH, NEXT_TOKEN_HASH, CLOCK.instant()))
                .thenThrow(failure);

            yield () -> service.rotateRefreshToken(TOKEN_VALUE);
          }

          default -> throw new IllegalArgumentException("Unsupported token operation.");
        };

    Logger logger = (Logger) LoggerFactory.getLogger(RefreshTokenService.class);

    ListAppender<ILoggingEvent> appender = new ListAppender<>();

    appender.start();

    logger.addAppender(appender);

    try {

      assertThatThrownBy(action)
          .isInstanceOfSatisfying(
              BusinessException.class,
              exception -> {
                assertThat(exception.getErrorCode()).isEqualTo(expectedErrorCode);

                assertThat(exception.getMessage())
                    .isEqualTo(expectedErrorCode.getMessage())
                    .doesNotContain(TOKEN_VALUE, TOKEN_HASH, NEXT_TOKEN_VALUE, NEXT_TOKEN_HASH);

                assertThat(exception.toString())
                    .doesNotContain(TOKEN_VALUE, TOKEN_HASH, NEXT_TOKEN_VALUE, NEXT_TOKEN_HASH);

                assertThat(exception.getCause()).isNull();
              });

      assertThat(appender.list)
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.getLevel()).isEqualTo(expectedLevel);

                assertThat(event.getFormattedMessage())
                    .contains(failure.getClass().getSimpleName())
                    .doesNotContain(
                        TOKEN_VALUE,
                        TOKEN_HASH,
                        NEXT_TOKEN_VALUE,
                        NEXT_TOKEN_HASH,
                        SENSITIVE_MESSAGE);

                assertThat(event.getThrowableProxy()).isNull();
              });

    } finally {

      logger.detachAppender(appender);

      appender.stop();
    }
  }

  @Test
  @DisplayName("不正なTokenをログに出力せずRedisアクセス前に拒否する")
  void rejectsMalformedTokenWithoutSensitiveLogs() {

    RefreshTokenGenerator generator = mock(RefreshTokenGenerator.class);

    RefreshTokenHasher hasher = mock(RefreshTokenHasher.class);

    RefreshTokenV3Repository repository = mock(RefreshTokenV3Repository.class);

    RefreshTokenService service =
        new RefreshTokenService(PROPERTIES, generator, hasher, repository, CLOCK);

    String malformedToken = TOKEN_VALUE + "=";

    Logger logger = (Logger) LoggerFactory.getLogger(RefreshTokenService.class);

    ListAppender<ILoggingEvent> appender = new ListAppender<>();

    appender.start();

    logger.addAppender(appender);

    try {

      assertThatThrownBy(() -> service.verifyRefreshToken(malformedToken))
          .isInstanceOfSatisfying(
              BusinessException.class,
              exception -> {
                assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID);

                assertThat(exception.getMessage()).doesNotContain(malformedToken, TOKEN_VALUE);

                assertThat(exception.getCause()).isNull();
              });

      assertThatThrownBy(() -> service.revokeRefreshToken(malformedToken))
          .isInstanceOfSatisfying(
              BusinessException.class,
              exception ->
                  assertThat(exception.getErrorCode())
                      .isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID));

      assertThatThrownBy(() -> service.rotateRefreshToken(malformedToken))
          .isInstanceOfSatisfying(
              BusinessException.class,
              exception ->
                  assertThat(exception.getErrorCode())
                      .isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID));

      assertThat(appender.list).isEmpty();

      verifyNoInteractions(generator, hasher, repository);

    } finally {

      logger.detachAppender(appender);

      appender.stop();
    }
  }
}
