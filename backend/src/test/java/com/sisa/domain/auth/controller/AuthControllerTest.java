package com.sisa.domain.auth.controller;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.auth.config.AuthRateLimitConfig;
import com.sisa.domain.auth.dto.request.ResendVerificationRequest;
import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.request.VerifyEmailRequest;
import com.sisa.domain.auth.dto.response.ResendVerificationResponse;
import com.sisa.domain.auth.dto.response.SignupResponse;
import com.sisa.domain.auth.dto.response.VerifyEmailResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.AuthRateLimitExceededException;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.service.*;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.domain.auth.verification.VerificationDeliveryStatus;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.GlobalExceptionHandler;
import com.sisa.global.security.*;
import java.time.LocalDateTime;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AuthController.class)
@ActiveProfiles("test")
@Import({
  SecurityConfig.class,
  SecurityErrorResponseWriter.class,
  CustomAuthenticationEntryPoint.class,
  CustomAccessDeniedHandler.class,
  GlobalExceptionHandler.class,
  AuthRateLimitConfig.class,
  AuthRateLimitFilter.class,
  ClientIpResolver.class,
  BearerTokenResolver.class
})
@DisplayName("会員・認証APIテスト")
class AuthControllerTest {
  private static final String RESEND_URL = "/api/auth/resend-verification-code";

  private static final String VALID_RESEND_REQUEST =
      """
      {
        "email": "user@example.com",
        "password": "TestPassword123!"
      }
      """;
  private static final String SIGNUP_URL = "/api/auth/signup";

  private static final String VALID_REQUEST =
      """
      {
        "email": "user@example.com",
        "password": "TestPassword123!",
        "displayName": "テストユーザー"
      }
      """;
  private static final String VERIFY_EMAIL_URL = "/api/auth/verify-email";

  private static final String VALID_VERIFICATION_REQUEST =
      """
      {
        "email": "user@example.com",
        "password": "TestPassword123!",
        "code": "012345"
      }
      """;
  @Autowired private MockMvc mockMvc;

  @MockitoBean private AuthService authService;

  @MockitoBean private AuthRateLimitService authRateLimitService;

  @MockitoBean private AuthenticatedUserService authenticatedUserService;

  @MockitoBean private JwtTokenProvider jwtTokenProvider;

  @MockitoBean private LoginService loginService;

  @MockitoBean private RefreshService refreshService;

  @MockitoBean private LogoutService logoutService;

  @MockitoBean private RefreshTokenCookieResolver refreshTokenCookieResolver;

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

    InOrder order = inOrder(authRateLimitService, authService);

    order
        .verify(authRateLimitService)
        .checkIp(org.mockito.ArgumentMatchers.eq(AuthRateLimitEndpoint.SIGNUP), anyString());

    order.verify(authRateLimitService).checkEmail(AuthRateLimitEndpoint.SIGNUP, "user@example.com");

    order
        .verify(authService)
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

    verify(authRateLimitService, never()).checkEmail(any(AuthRateLimitEndpoint.class), anyString());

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

    verify(authRateLimitService, never()).checkEmail(any(AuthRateLimitEndpoint.class), anyString());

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

  @Test
  @DisplayName("正常なメール認証リクエストは200とACTIVEを返す")
  void returnsOkForSuccessfulEmailVerification() throws Exception {

    LocalDateTime verifiedAt = LocalDateTime.of(2026, 12, 10, 23, 45, 12);

    VerifyEmailResponse response =
        new VerifyEmailResponse(1L, "user@example.com", UserStatus.ACTIVE, verifiedAt);

    when(authService.verifyEmail(any(VerifyEmailRequest.class))).thenReturn(response);

    mockMvc
        .perform(
            post(VERIFY_EMAIL_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_VERIFICATION_REQUEST))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.userId").value(1))
        .andExpect(jsonPath("$.email").value("user@example.com"))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.emailVerifiedAt").value("2026-12-10T23:45:12"))
        .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.code").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.codeHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(content().string(not(containsString("TestPassword123!"))))
        .andExpect(content().string(not(containsString("012345"))));

    verify(authService)
        .verifyEmail(new VerifyEmailRequest("user@example.com", "TestPassword123!", "012345"));
  }

  @Test
  @DisplayName("メールアドレスを正規化し認証情報を変更せずに渡す")
  void normalizesEmailVerificationRequest() throws Exception {

    String request =
        """
        {
          "email": "  USER@EXAMPLE.COM  ",
          "password": " TestPassword123! ",
          "code": "012345"
        }
        """;

    when(authService.verifyEmail(any(VerifyEmailRequest.class)))
        .thenReturn(
            new VerifyEmailResponse(
                1L,
                "user@example.com",
                UserStatus.ACTIVE,
                LocalDateTime.of(2026, 12, 10, 23, 45, 12)));

    mockMvc
        .perform(
            post(VERIFY_EMAIL_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isOk());

    InOrder order = inOrder(authRateLimitService, authService);

    order
        .verify(authRateLimitService)
        .checkIp(org.mockito.ArgumentMatchers.eq(AuthRateLimitEndpoint.VERIFY_EMAIL), anyString());

    order
        .verify(authRateLimitService)
        .checkEmail(AuthRateLimitEndpoint.VERIFY_EMAIL, "user@example.com");

    order
        .verify(authService)
        .verifyEmail(new VerifyEmailRequest("user@example.com", " TestPassword123! ", "012345"));
  }

  @ParameterizedTest
  @CsvSource({
    "EMAIL_VERIFICATION_FAILED, 400",
    "VERIFICATION_CODE_INVALID, 400",
    "VERIFICATION_CODE_EXPIRED, 400",
    "VERIFICATION_ATTEMPTS_EXCEEDED, 429",
    "VERIFICATION_UNAVAILABLE, 503"
  })
  @DisplayName("メール認証エラーに対応するHTTPステータスを返す")
  void returnsEmailVerificationError(AuthErrorCode errorCode, int expectedStatus) throws Exception {

    when(authService.verifyEmail(any(VerifyEmailRequest.class)))
        .thenThrow(new BusinessException(errorCode));

    mockMvc
        .perform(
            post(VERIFY_EMAIL_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_VERIFICATION_REQUEST))
        .andExpect(status().is(expectedStatus))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(expectedStatus))
        .andExpect(jsonPath("$.code").value(errorCode.getCode()))
        .andExpect(jsonPath("$.detail").value(errorCode.getMessage()))
        .andExpect(jsonPath("$.instance").value(VERIFY_EMAIL_URL))
        .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.codeHash").doesNotHaveJsonPath())
        .andExpect(content().string(not(containsString("TestPassword123!"))))
        .andExpect(content().string(not(containsString("012345"))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidVerificationRequests")
  @DisplayName("不正なメール認証リクエストは400を返す")
  void rejectsInvalidEmailVerificationRequest(String description, String request, String field)
      throws Exception {

    mockMvc
        .perform(
            post(VERIFY_EMAIL_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[?(@.field == '%s')]".formatted(field)).isNotEmpty())
        .andExpect(content().string(not(containsString("TestPassword123!"))));

    verify(authRateLimitService, never()).checkEmail(any(AuthRateLimitEndpoint.class), anyString());

    verifyNoInteractions(authService);
  }

  private static Stream<Arguments> invalidVerificationRequests() {

    return Stream.of(
        Arguments.of(
            "メールアドレスがnull",
            createVerificationRequest("null", "\"TestPassword123!\"", "\"012345\""),
            "email"),
        Arguments.of(
            "メールアドレスの形式が不正",
            createVerificationRequest("\"invalid-email\"", "\"TestPassword123!\"", "\"012345\""),
            "email"),
        Arguments.of(
            "パスワードがnull",
            createVerificationRequest("\"user@example.com\"", "null", "\"012345\""),
            "password"),
        Arguments.of(
            "パスワードが8文字未満",
            createVerificationRequest("\"user@example.com\"", "\"1234567\"", "\"012345\""),
            "password"),
        Arguments.of(
            "認証コードがnull",
            createVerificationRequest("\"user@example.com\"", "\"TestPassword123!\"", "null"),
            "code"),
        Arguments.of(
            "認証コードが5桁",
            createVerificationRequest("\"user@example.com\"", "\"TestPassword123!\"", "\"12345\""),
            "code"),
        Arguments.of(
            "認証コードが7桁",
            createVerificationRequest(
                "\"user@example.com\"", "\"TestPassword123!\"", "\"1234567\""),
            "code"),
        Arguments.of(
            "認証コードに英字を含む",
            createVerificationRequest("\"user@example.com\"", "\"TestPassword123!\"", "\"abcdef\""),
            "code"));
  }

  private static String createVerificationRequest(String email, String password, String code) {

    return """
    {
      "email": %s,
      "password": %s,
      "code": %s
    }
    """
        .formatted(email, password, code);
  }

  @Test
  @DisplayName("CSRFトークンがないメール認証リクエストを拒否する")
  void rejectsEmailVerificationWithoutCsrf() throws Exception {

    mockMvc
        .perform(
            post(VERIFY_EMAIL_URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_VERIFICATION_REQUEST))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verify(authRateLimitService, never()).checkEmail(any(AuthRateLimitEndpoint.class), anyString());

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("不正なCSRFトークンを含むメール認証リクエストを拒否する")
  void rejectsEmailVerificationWithInvalidCsrf() throws Exception {

    mockMvc
        .perform(
            post(VERIFY_EMAIL_URL)
                .with(csrf().asHeader().useInvalidToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_VERIFICATION_REQUEST))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verify(authRateLimitService, never()).checkEmail(any(AuthRateLimitEndpoint.class), anyString());

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("不正なJSONによるメール認証リクエストは400を返す")
  void rejectsMalformedEmailVerificationJson() throws Exception {

    mockMvc
        .perform(
            post(VERIFY_EMAIL_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_MALFORMED_JSON"));

    verify(authRateLimitService, never()).checkEmail(any(AuthRateLimitEndpoint.class), anyString());

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("予期しないメール認証処理の例外は500を返す")
  void returnsInternalErrorForUnexpectedVerificationFailure() throws Exception {

    when(authService.verifyEmail(any(VerifyEmailRequest.class)))
        .thenThrow(new IllegalStateException("Unexpected internal verification failure."));

    mockMvc
        .perform(
            post(VERIFY_EMAIL_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_VERIFICATION_REQUEST))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_SERVER_ERROR"))
        .andExpect(jsonPath("$.trace").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.exception").doesNotHaveJsonPath())
        .andExpect(
            content().string(not(containsString("Unexpected internal verification failure."))));
  }

  @ParameterizedTest
  @EnumSource(
      value = VerificationDeliveryStatus.class,
      names = {"SENT", "NOT_CONFIRMED"})
  @DisplayName("正常な再発行リクエストは200とメール送信状態を返す")
  void returnsOkForSuccessfulResend(VerificationDeliveryStatus deliveryStatus) throws Exception {

    ResendVerificationResponse response =
        new ResendVerificationResponse(1L, "user@example.com", UserStatus.PENDING, deliveryStatus);

    when(authService.resendVerificationCode(any(ResendVerificationRequest.class)))
        .thenReturn(response);

    mockMvc
        .perform(
            post(RESEND_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_RESEND_REQUEST))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.userId").value(1))
        .andExpect(jsonPath("$.email").value("user@example.com"))
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.verificationDeliveryStatus").value(deliveryStatus.name()))
        .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.code").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.verificationCode").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.codeHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(content().string(not(containsString("TestPassword123!"))));

    verify(authService)
        .resendVerificationCode(
            new ResendVerificationRequest("user@example.com", "TestPassword123!"));
  }

  @Test
  @DisplayName("再発行リクエストのメールアドレスを正規化する")
  void normalizesResendRequestWithoutChangingPassword() throws Exception {

    String request =
        """
        {
          "email": "  USER@EXAMPLE.COM  ",
          "password": " TestPassword123! "
        }
        """;

    when(authService.resendVerificationCode(any(ResendVerificationRequest.class)))
        .thenReturn(
            new ResendVerificationResponse(
                1L, "user@example.com", UserStatus.PENDING, VerificationDeliveryStatus.SENT));

    mockMvc
        .perform(
            post(RESEND_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isOk());

    InOrder order = inOrder(authRateLimitService, authService);

    order
        .verify(authRateLimitService)
        .checkIp(
            org.mockito.ArgumentMatchers.eq(AuthRateLimitEndpoint.RESEND_VERIFICATION_CODE),
            anyString());

    order
        .verify(authRateLimitService)
        .checkEmail(AuthRateLimitEndpoint.RESEND_VERIFICATION_CODE, "user@example.com");

    order
        .verify(authService)
        .resendVerificationCode(
            new ResendVerificationRequest("user@example.com", " TestPassword123! "));
  }

  @ParameterizedTest
  @CsvSource({
    "VERIFICATION_RESEND_FAILED, 400",
    "VERIFICATION_RESEND_COOLDOWN, 429",
    "VERIFICATION_RESEND_LIMIT_EXCEEDED, 429",
    "VERIFICATION_UNAVAILABLE, 503"
  })
  @DisplayName("再発行エラーに対応するHTTPステータスを返す")
  void returnsVerificationResendError(AuthErrorCode errorCode, int expectedStatus)
      throws Exception {

    when(authService.resendVerificationCode(any(ResendVerificationRequest.class)))
        .thenThrow(new BusinessException(errorCode));

    mockMvc
        .perform(
            post(RESEND_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_RESEND_REQUEST))
        .andExpect(status().is(expectedStatus))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(expectedStatus))
        .andExpect(jsonPath("$.code").value(errorCode.getCode()))
        .andExpect(jsonPath("$.detail").value(errorCode.getMessage()))
        .andExpect(jsonPath("$.instance").value(RESEND_URL))
        .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.verificationCode").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.codeHash").doesNotHaveJsonPath())
        .andExpect(content().string(not(containsString("TestPassword123!"))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidResendRequests")
  @DisplayName("不正な再発行リクエストは400を返す")
  void rejectsInvalidResendRequest(String description, String request, String field)
      throws Exception {

    mockMvc
        .perform(
            post(RESEND_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[?(@.field == '%s')]".formatted(field)).isNotEmpty())
        .andExpect(content().string(not(containsString("TestPassword123!"))));

    verify(authRateLimitService, never()).checkEmail(any(AuthRateLimitEndpoint.class), anyString());

    verifyNoInteractions(authService);
  }

  @ParameterizedTest
  @MethodSource("rateLimitRequests")
  @DisplayName("メールアドレス単位のリクエスト制限を超えた場合は429を返す")
  void rejectsRequestsWhenEmailRateLimitIsExceeded(
      String url, String request, AuthRateLimitEndpoint endpoint) throws Exception {

    doThrow(new AuthRateLimitExceededException(120L))
        .when(authRateLimitService)
        .checkEmail(endpoint, "user@example.com");

    mockMvc
        .perform(
            post(url)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isTooManyRequests())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "120"))
        .andExpect(jsonPath("$.status").value(429))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
        .andExpect(jsonPath("$.detail").value("Too many requests. Please try again later."))
        .andExpect(jsonPath("$.instance").value(url))
        .andExpect(content().string(not(containsString("user@example.com"))))
        .andExpect(content().string(not(containsString("TestPassword123!"))));

    verify(authRateLimitService).checkEmail(endpoint, "user@example.com");

    verifyNoInteractions(authService);
  }

  @ParameterizedTest
  @MethodSource("rateLimitRequests")
  @DisplayName("メールアドレス単位のリクエスト制限を確認できない場合は503を返す")
  void rejectsRequestsWhenEmailRateLimitIsUnavailable(
      String url, String request, AuthRateLimitEndpoint endpoint) throws Exception {

    doThrow(new BusinessException(AuthErrorCode.RATE_LIMIT_UNAVAILABLE))
        .when(authRateLimitService)
        .checkEmail(endpoint, "user@example.com");

    mockMvc
        .perform(
            post(url)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
        .andExpect(jsonPath("$.status").value(503))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(jsonPath("$.detail").value("Authentication is temporarily unavailable."))
        .andExpect(jsonPath("$.instance").value(url));

    verify(authRateLimitService).checkEmail(endpoint, "user@example.com");

    verifyNoInteractions(authService);
  }

  @ParameterizedTest
  @MethodSource("rateLimitRequests")
  @DisplayName("メールアドレス単位のリクエスト制限処理で予期しない例外が発生した場合は500を返す")
  void returnsInternalServerErrorWhenEmailRateLimitFailsUnexpectedly(
      String url, String request, AuthRateLimitEndpoint endpoint) throws Exception {

    doThrow(new IllegalStateException("Unexpected rate limit failure."))
        .when(authRateLimitService)
        .checkEmail(endpoint, "user@example.com");

    mockMvc
        .perform(
            post(url)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(500))
        .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_SERVER_ERROR"))
        .andExpect(jsonPath("$.detail").value("An unexpected server error occurred."))
        .andExpect(jsonPath("$.instance").value(url))
        .andExpect(content().string(not(containsString("Unexpected rate limit failure."))));

    verifyNoInteractions(authService);
  }

  @ParameterizedTest
  @MethodSource("rateLimitRequests")
  @DisplayName("IP単位のリクエスト制限を超えた場合はメールアドレス単位の制限を確認しない")
  void skipsEmailRateLimitWhenIpRateLimitIsExceeded(
      String url, String request, AuthRateLimitEndpoint endpoint) throws Exception {

    doThrow(new AuthRateLimitExceededException(30L))
        .when(authRateLimitService)
        .checkIp(org.mockito.ArgumentMatchers.eq(endpoint), anyString());

    mockMvc
        .perform(
            post(url)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "30"))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"));

    verify(authRateLimitService, never()).checkEmail(any(AuthRateLimitEndpoint.class), anyString());

    verifyNoInteractions(authService);
  }

  private static Stream<Arguments> invalidResendRequests() {

    return Stream.of(
        Arguments.of(
            "メールアドレスがnull", createResendRequestJson("null", "\"TestPassword123!\""), "email"),
        Arguments.of(
            "メールアドレスの形式が不正",
            createResendRequestJson("\"invalid-email\"", "\"TestPassword123!\""),
            "email"),
        Arguments.of(
            "パスワードがnull", createResendRequestJson("\"user@example.com\"", "null"), "password"),
        Arguments.of(
            "パスワードが8文字未満",
            createResendRequestJson("\"user@example.com\"", "\"1234567\""),
            "password"),
        Arguments.of(
            "メールアドレスが存在しない",
            """
            {"password":"TestPassword123!"}
            """,
            "email"),
        Arguments.of(
            "パスワードが存在しない",
            """
            {"email":"user@example.com"}
            """,
            "password"));
  }

  private static String createResendRequestJson(String email, String password) {

    return """
    {
      "email": %s,
      "password": %s
    }
    """
        .formatted(email, password);
  }

  @Test
  @DisplayName("CSRFトークンがない再発行リクエストを拒否する")
  void rejectsResendWithoutCsrf() throws Exception {

    mockMvc
        .perform(
            post(RESEND_URL).contentType(MediaType.APPLICATION_JSON).content(VALID_RESEND_REQUEST))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verify(authRateLimitService, never()).checkEmail(any(AuthRateLimitEndpoint.class), anyString());

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("不正なCSRFトークンを含む再発行リクエストを拒否する")
  void rejectsResendWithInvalidCsrf() throws Exception {

    mockMvc
        .perform(
            post(RESEND_URL)
                .with(csrf().asHeader().useInvalidToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_RESEND_REQUEST))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verify(authRateLimitService, never()).checkEmail(any(AuthRateLimitEndpoint.class), anyString());

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("不正なJSONによる再発行リクエストは400を返す")
  void rejectsMalformedResendJson() throws Exception {

    mockMvc
        .perform(
            post(RESEND_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_MALFORMED_JSON"));

    verify(authRateLimitService, never()).checkEmail(any(AuthRateLimitEndpoint.class), anyString());

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("予期しない再発行処理の例外は500を返す")
  void returnsInternalErrorForUnexpectedResendFailure() throws Exception {

    when(authService.resendVerificationCode(any(ResendVerificationRequest.class)))
        .thenThrow(new IllegalStateException("Unexpected resend failure."));

    mockMvc
        .perform(
            post(RESEND_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_RESEND_REQUEST))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_SERVER_ERROR"))
        .andExpect(jsonPath("$.trace").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.exception").doesNotHaveJsonPath())
        .andExpect(content().string(not(containsString("Unexpected resend failure."))));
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

  private static Stream<Arguments> rateLimitRequests() {

    return Stream.of(
        Arguments.of(SIGNUP_URL, VALID_REQUEST, AuthRateLimitEndpoint.SIGNUP),
        Arguments.of(
            VERIFY_EMAIL_URL, VALID_VERIFICATION_REQUEST, AuthRateLimitEndpoint.VERIFY_EMAIL),
        Arguments.of(
            RESEND_URL, VALID_RESEND_REQUEST, AuthRateLimitEndpoint.RESEND_VERIFICATION_CODE));
  }
}
