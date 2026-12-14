package com.sisa.domain.auth.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;

@DisplayName("ログイン関連エラーコードの単体テスト")
class AuthErrorCodeLoginTest {

  @ParameterizedTest
  @MethodSource("loginErrorCodes")
  @DisplayName("ログイン関連エラーコードの仕様を確認する")
  void verifiesLoginErrorCode(
      AuthErrorCode errorCode,
      HttpStatus expectedStatus,
      String expectedCode,
      String expectedMessage) {

    assertThat(errorCode.getStatus()).isEqualTo(expectedStatus);

    assertThat(errorCode.getCode()).isEqualTo(expectedCode);

    assertThat(errorCode.getMessage()).isEqualTo(expectedMessage);
  }

  private static Stream<Arguments> loginErrorCodes() {

    return Stream.of(
        Arguments.of(
            AuthErrorCode.LOGIN_FAILED,
            HttpStatus.UNAUTHORIZED,
            "AUTH_LOGIN_FAILED",
            "Invalid email or password."),
        Arguments.of(
            AuthErrorCode.LOGIN_OPERATION_FAILED,
            HttpStatus.INTERNAL_SERVER_ERROR,
            "AUTH_LOGIN_OPERATION_FAILED",
            "Login operation failed."));
  }
}
