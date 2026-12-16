package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.ratelimit.RateLimitIdentifierHasher;
import com.sisa.domain.auth.ratelimit.RateLimitScope;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(
    properties = {
      "app.auth.google.enabled=false",
      "app.auth.rate-limit.google-challenge.ip.max-requests=10000",
      "app.auth.rate-limit.google-login.ip.max-requests=10000"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@DisplayName("Google認証無効時のAPI・Security統合テスト")
class GoogleLoginDisabledIntegrationTest {
  private static final String IP = "192.0.2.152";
  private static final List<String> SESSION_PREFIXES =
      List.of("auth:google:challenge:v1:", "auth:refresh-token:v2:", "auth:refresh-family:v2:");

  @Autowired private MockMvc mockMvc;
  @Autowired private StringRedisTemplate redisTemplate;
  @Autowired private RateLimitIdentifierHasher identifierHasher;

  @AfterEach
  void cleanUp() {
    for (AuthRateLimitEndpoint endpoint :
        List.of(AuthRateLimitEndpoint.GOOGLE_CHALLENGE, AuthRateLimitEndpoint.GOOGLE_LOGIN)) {
      redisTemplate.delete(
          "auth:rate-limit:ip:"
              + endpoint.getKey()
              + ":"
              + identifierHasher.hash(endpoint, RateLimitScope.IP, IP));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/auth/google/challenge", "/api/auth/google/login"})
  @DisplayName("無効時は有効なCSRFでもGoogle認証を開始できない")
  void rejectsDisabledGoogleAuthentication(String path) throws Exception {
    Set<String> before = sessionKeys();
    MvcResult csrf =
        mockMvc
            .perform(get("/api/auth/csrf"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andReturn();
    Cookie csrfCookie = csrf.getResponse().getCookie("XSRF-TOKEN");
    assertThat(csrfCookie).isNotNull();
    String token = JsonPath.read(csrf.getResponse().getContentAsString(), "$.token");
    var request =
        post(path)
            .with(
                http -> {
                  http.setRemoteAddr(IP);
                  return http;
                })
            .cookie(csrfCookie)
            .header("X-XSRF-TOKEN", token);
    if (path.endsWith("/login")) {
      request
          .contentType(MediaType.APPLICATION_JSON)
          .content("{\"credential\":\"mock.google.id-token\"}");
    }
    mockMvc
        .perform(request)
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value(AuthErrorCode.GOOGLE_AUTH_DISABLED.getCode()))
        .andExpect(jsonPath("$.nonce").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(
            result ->
                assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                    .noneMatch(
                        value ->
                            value.startsWith("google_auth_challenge=")
                                || value.startsWith("refresh_token=")));
    assertThat(sessionKeys()).isEqualTo(before);
  }

  private Set<String> sessionKeys() {
    Set<String> result = new HashSet<>();
    for (String prefix : SESSION_PREFIXES) {
      Set<String> keys = redisTemplate.keys(prefix + "*");
      if (keys != null) {
        result.addAll(keys);
      }
    }
    return result;
  }
}
