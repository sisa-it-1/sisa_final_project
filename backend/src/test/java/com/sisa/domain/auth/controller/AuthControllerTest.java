package com.sisa.domain.auth.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.response.SignupResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.service.AuthService;
import com.sisa.domain.auth.verification.VerificationDeliveryStatus;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.GlobalExceptionHandler;
import com.sisa.global.security.CustomAccessDeniedHandler;
import com.sisa.global.security.CustomAuthenticationEntryPoint;
import com.sisa.global.security.SecurityConfig;
import com.sisa.global.security.SecurityErrorResponseWriter;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AuthController.class)
@Import({
  SecurityConfig.class,
  SecurityErrorResponseWriter.class,
  CustomAuthenticationEntryPoint.class,
  CustomAccessDeniedHandler.class,
  GlobalExceptionHandler.class
})
@DisplayName("会員登録APIテスト")
class AuthControllerTest {

  private static final String SIGNUP_URL = "/api/auth/signup";

  private static final String VALID_REQUEST =
      """
      {
        "email": "user@example.com",
        "password": "TestPassword123!",
        "displayName": "テストユーザー"
      }
      """;

  @Autowired private MockMvc mockMvc;

  @MockitoBean private AuthService authService;

  @ParameterizedTest
  @EnumSource(VerificationDeliveryStatus.class)
  @DisplayName("正常な会員登録リクエストはメール送信状態と201を返す")
  void returnsCreatedForValidRequest(VerificationDeliveryStatus deliveryStatus) throws Exception {

    SignupResponse response =
        new SignupResponse(1L, "user@example.com", "テストユーザー", UserStatus.PENDING, deliveryStatus);

    when(authService.signup(any(SignupRequest.class))).thenReturn(response);

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_REQUEST))
        .andExpect(status().isCreated())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.userId").value(1))
        .andExpect(jsonPath("$.email").value("user@example.com"))
        .andExpect(jsonPath("$.displayName").value("テストユーザー"))
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.verificationDeliveryStatus").value(deliveryStatus.name()))
        .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.code").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.verificationCode").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.codeHash").doesNotHaveJsonPath());

    verify(authService)
        .signup(new SignupRequest("user@example.com", "TestPassword123!", "テストユーザー"));
  }

  @Test
  @DisplayName("メールアドレスと表示名を正規化しパスワードは変更しない")
  void normalizesRequestWithoutChangingPassword() throws Exception {
    String request =
        """
        {
          "email": "  USER@EXAMPLE.COM  ",
          "password": " TestPassword123! ",
          "displayName": "  テストユーザー  "
        }
        """;

    when(authService.signup(any(SignupRequest.class)))
        .thenReturn(
            new SignupResponse(
                1L,
                "user@example.com",
                "テストユーザー",
                UserStatus.PENDING,
                VerificationDeliveryStatus.NOT_SENT));

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.email").value("user@example.com"))
        .andExpect(jsonPath("$.displayName").value("テストユーザー"));

    verify(authService)
        .signup(new SignupRequest("user@example.com", " TestPassword123! ", "テストユーザー"));
  }

  @Test
  @DisplayName("登録済みのメールアドレスの場合は409を返す")
  void returnsConflictForDuplicateEmail() throws Exception {
    when(authService.signup(any(SignupRequest.class)))
        .thenThrow(new BusinessException(AuthErrorCode.EMAIL_ALREADY_EXISTS));

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_REQUEST))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(409))
        .andExpect(jsonPath("$.code").value("AUTH_EMAIL_ALREADY_EXISTS"))
        .andExpect(jsonPath("$.instance").value(SIGNUP_URL));
  }

  @Test
  @DisplayName("不正なJSONリクエストは400を返す")
  void returnsBadRequestForMalformedJson() throws Exception {
    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("COMMON_MALFORMED_JSON"));

    verifyNoInteractions(authService);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidRequests")
  @DisplayName("不正な入力値は400を返す")
  void rejectsInvalidRequest(String description, String request, String field) throws Exception {

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[?(@.field == '%s')]".formatted(field)).isNotEmpty());

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("予期しない内部エラーが発生した場合は500を返す")
  void returnsInternalServerErrorForUnexpectedFailure() throws Exception {

    when(authService.signup(any(SignupRequest.class)))
        .thenThrow(new IllegalStateException("Unexpected internal implementation failure."));

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_REQUEST))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(500))
        .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_SERVER_ERROR"))
        .andExpect(jsonPath("$.detail").value("An unexpected server error occurred."))
        .andExpect(jsonPath("$.instance").value(SIGNUP_URL))
        .andExpect(jsonPath("$.trace").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.exception").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.verificationCode").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.codeHash").doesNotHaveJsonPath());
  }

  private static Stream<Arguments> invalidRequests() {
    return Stream.of(
        Arguments.of(
            "メールアドレスがnull", createRequest("null", "\"TestPassword123!\"", "\"テスト\""), "email"),
        Arguments.of(
            "メールアドレスが空白", createRequest("\"   \"", "\"TestPassword123!\"", "\"テスト\""), "email"),
        Arguments.of(
            "メールアドレスの形式が不正",
            createRequest("\"invalid-email\"", "\"TestPassword123!\"", "\"テスト\""),
            "email"),
        Arguments.of(
            "メールアドレスに非ASCII文字を含む",
            createRequest("\"ユーザー@example.com\"", "\"TestPassword123!\"", "\"テスト\""),
            "email"),
        Arguments.of(
            "メールアドレスが254文字を超える",
            createRequest(
                "\"" + "a".repeat(255) + "@example.com\"", "\"TestPassword123!\"", "\"テスト\""),
            "email"),
        Arguments.of(
            "パスワードがnull", createRequest("\"user@example.com\"", "null", "\"テスト\""), "password"),
        Arguments.of(
            "パスワードが8文字未満",
            createRequest("\"user@example.com\"", "\"1234567\"", "\"テスト\""),
            "password"),
        Arguments.of(
            "パスワードが72バイトを超える",
            createRequest("\"user@example.com\"", "\"" + "あ".repeat(25) + "\"", "\"テスト\""),
            "password"),
        Arguments.of(
            "表示名がnull",
            createRequest("\"user@example.com\"", "\"TestPassword123!\"", "null"),
            "displayName"),
        Arguments.of(
            "表示名が空白",
            createRequest("\"user@example.com\"", "\"TestPassword123!\"", "\"   \""),
            "displayName"),
        Arguments.of(
            "表示名が100文字を超える",
            createRequest(
                "\"user@example.com\"", "\"TestPassword123!\"", "\"" + "あ".repeat(101) + "\""),
            "displayName"));
  }

  private static String createRequest(String email, String password, String displayName) {

    return """
    {
      "email": %s,
      "password": %s,
      "displayName": %s
    }
    """
        .formatted(email, password, displayName);
  }
}
