package com.sisa.global.error;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.AuthRateLimitExceededException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@DisplayName("共通例外処理テスト")
class GlobalExceptionHandlerTest {

  private MockMvc mockMvc;

  @BeforeEach
  void setUp() {
    mockMvc =
        standaloneSetup(new TestController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
  }

  @Test
  @DisplayName("正常なリクエストは200を返す")
  void returnsOkForValidRequest() throws Exception {
    mockMvc
        .perform(get("/test/errors/normal"))
        .andExpect(status().isOk())
        .andExpect(content().string("OK"));
  }

  @Test
  @DisplayName("ビジネス例外は指定されたエラーコードを返す")
  void handlesBusinessException() throws Exception {
    mockMvc
        .perform(get("/test/errors/business"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(404))
        .andExpect(jsonPath("$.title").value("Not Found"))
        .andExpect(jsonPath("$.code").value("COMMON_RESOURCE_NOT_FOUND"))
        .andExpect(jsonPath("$.detail").value("Resource not found."));
  }

  @Test
  @DisplayName("バリデーションエラーは対象フィールドを返す")
  void handlesValidationException() throws Exception {
    mockMvc
        .perform(
            post("/test/errors/validation")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "email": "invalid-email",
                      "name": ""
                    }
                    """))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors.length()").value(2))
        .andExpect(jsonPath("$.errors[*].field").value(containsInAnyOrder("email", "name")))
        .andExpect(content().string(not(containsString("invalid-email"))));
  }

  @Test
  @DisplayName("不正なJSONリクエストは400を返す")
  void handlesMalformedJson() throws Exception {
    mockMvc
        .perform(
            post("/test/errors/validation")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.code").value("COMMON_MALFORMED_JSON"));
  }

  @Test
  @DisplayName("リクエストボディが存在しない場合は400を返す")
  void handlesMissingRequestBody() throws Exception {
    mockMvc
        .perform(post("/test/errors/validation").contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.code").value("COMMON_MALFORMED_JSON"));
  }

  @Test
  @DisplayName("許可されていないHTTPメソッドは405を返す")
  void handlesMethodNotAllowed() throws Exception {
    mockMvc
        .perform(post("/test/errors/normal"))
        .andExpect(status().isMethodNotAllowed())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(405))
        .andExpect(jsonPath("$.code").value("COMMON_METHOD_NOT_ALLOWED"))
        .andExpect(header().string(HttpHeaders.ALLOW, containsString("GET")));
  }

  @Test
  @DisplayName("サポートされていないContent-Typeは415を返す")
  void handlesUnsupportedMediaType() throws Exception {
    mockMvc
        .perform(
            post("/test/errors/validation")
                .contentType(MediaType.TEXT_PLAIN)
                .content("invalid request"))
        .andExpect(status().isUnsupportedMediaType())
        .andExpect(jsonPath("$.status").value(415))
        .andExpect(jsonPath("$.code").value("COMMON_HTTP_415"));
  }

  @Test
  @DisplayName("存在しないURLへのリクエストは404を返す")
  void handlesNotFound() throws Exception {
    mockMvc
        .perform(get("/test/errors/not-found"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(404))
        .andExpect(jsonPath("$.code").value("COMMON_RESOURCE_NOT_FOUND"));
  }

  @Test
  @DisplayName("予期しない例外は500を返し内部情報を公開しない")
  void handlesUnexpectedException() throws Exception {
    mockMvc
        .perform(get("/test/errors/unexpected"))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(500))
        .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_SERVER_ERROR"))
        .andExpect(jsonPath("$.detail").value("An unexpected server error occurred."))
        .andExpect(jsonPath("$.trace").doesNotExist())
        .andExpect(jsonPath("$.exception").doesNotExist())
        .andExpect(content().string(not(containsString("internal-sensitive-information"))));
  }

  @Test
  @DisplayName("リクエスト制限超過例外は429とRetry-Afterヘッダーを返す")
  void handlesAuthRateLimitExceededException() throws Exception {

    mockMvc
        .perform(get("/test/errors/rate-limit"))
        .andExpect(status().isTooManyRequests())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "45"))
        .andExpect(jsonPath("$.status").value(429))
        .andExpect(jsonPath("$.title").value("Too Many Requests"))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
        .andExpect(jsonPath("$.detail").value("Too many requests. Please try again later."))
        .andExpect(jsonPath("$.instance").value("/test/errors/rate-limit"));
  }

  @Test
  @DisplayName("リクエスト制限機能が利用できない場合は503を返す")
  void handlesAuthRateLimitUnavailableException() throws Exception {

    mockMvc
        .perform(get("/test/errors/rate-limit-unavailable"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
        .andExpect(jsonPath("$.status").value(503))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(jsonPath("$.detail").value("Authentication is temporarily unavailable."));
  }

  @Test
  @DisplayName("既存の認証試行回数制限例外は従来の429レスポンスを維持する")
  void preservesExistingTooManyRequestsResponse() throws Exception {

    mockMvc
        .perform(get("/test/errors/verification-attempts-exceeded"))
        .andExpect(status().isTooManyRequests())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
        .andExpect(jsonPath("$.status").value(429))
        .andExpect(jsonPath("$.code").value("AUTH_VERIFICATION_ATTEMPTS_EXCEEDED"))
        .andExpect(
            jsonPath("$.detail")
                .value("The maximum number of verification attempts has been exceeded."));
  }

  @RestController
  @RequestMapping("/test/errors")
  static class TestController {

    @GetMapping("/normal")
    public String normal() {
      return "OK";
    }

    @GetMapping("/business")
    public void businessException() {
      throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
    }

    @PostMapping(value = "/validation", consumes = MediaType.APPLICATION_JSON_VALUE)
    public void validate(@Valid @RequestBody TestRequest request) {}

    @GetMapping("/unexpected")
    public void unexpectedException() {
      throw new IllegalStateException("internal-sensitive-information");
    }

    @GetMapping("/rate-limit")
    public void rateLimitExceeded() {

      throw new AuthRateLimitExceededException(45L);
    }

    @GetMapping("/rate-limit-unavailable")
    public void rateLimitUnavailable() {

      throw new BusinessException(AuthErrorCode.RATE_LIMIT_UNAVAILABLE);
    }

    @GetMapping("/verification-attempts-exceeded")
    public void verificationAttemptsExceeded() {

      throw new BusinessException(AuthErrorCode.VERIFICATION_ATTEMPTS_EXCEEDED);
    }
  }

  public record TestRequest(@NotBlank @Email String email, @NotBlank String name) {}
}
