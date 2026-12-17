package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.mysql.MySQLContainer;

@SpringBootTest(
    properties = {
      "spring.datasource.hikari.connection-timeout=1000",
      "spring.datasource.hikari.validation-timeout=500",
      "spring.data.redis.timeout=1s",
      "spring.data.redis.connect-timeout=1s"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("JWT認証基盤の実コンテナ障害統合テスト")
class JwtAuthenticationFailureIntegrationTest {

  private static final String ME_URL = "/api/auth/me";

  private static final String DISPLAY_NAME = "障害テストユーザー";

  @Autowired private MockMvc mockMvc;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private JwtTokenProvider jwtTokenProvider;

  @Autowired
  @Qualifier("mysqlContainer") private MySQLContainer mysql;

  @Autowired
  @Qualifier("redisContainer") private GenericContainer<?> redis;

  @Test
  @Timeout(120)
  @DisplayName("Redis障害時はJWT認証を維持しMySQL障害時はFail Closedとする")
  void handlesActualRedisAndMysqlFailures() throws Exception {

    assertThat(mysql.isRunning()).isTrue();

    assertThat(redis.isRunning()).isTrue();

    String email = "jwt-failure-" + UUID.randomUUID() + "@example.com";

    jdbcTemplate.update(
        """
        INSERT INTO users (
            email,
            display_name,
            status,
            email_verified_at,
            created_at,
            updated_at
        )
        VALUES (?, ?, 'ACTIVE',
                CURRENT_TIMESTAMP(6),
                CURRENT_TIMESTAMP(6),
                CURRENT_TIMESTAMP(6))
        """,
        email,
        DISPLAY_NAME);

    Long userId =
        jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);

    assertThat(userId).isNotNull().isPositive();

    String accessToken =
        jwtTokenProvider
            .issueAccessToken(
                userId,
                new AccessTokenContext(
                    TenantContext.account(),
                    UUID.fromString("550e8400-e29b-41d4-a716-446655440000")))
            .tokenValue();

    // 正常な状態で認証できることを確認する。
    assertSuccessfulAuthentication(performMe(accessToken), userId, email);

    // テスト専用Redisコンテナを停止する。
    redis.stop();

    assertThat(redis.isRunning()).isFalse();

    assertThat(mysql.isRunning()).isTrue();

    // Access Token認証はRedisに依存しない。
    assertSuccessfulAuthentication(performMe(accessToken), userId, email);

    // テスト専用MySQLコンテナを停止する。
    mysql.stop();

    assertThat(mysql.isRunning()).isFalse();

    // 現在の会員状態を確認できない場合は認証を許可しない。
    performMe(accessToken)
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(500))
        .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_SERVER_ERROR"))
        .andExpect(jsonPath("$.instance").value(ME_URL))
        .andExpect(jsonPath("$.userId").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.email").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
        .andExpect(result -> assertThat(result.getRequest().getSession(false)).isNull());

    // DB障害後も認証情報なしのリクエストは拒否する。
    mockMvc
        .perform(get(ME_URL))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
  }

  private ResultActions performMe(String accessToken) throws Exception {

    return mockMvc.perform(get(ME_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken));
  }

  private static void assertSuccessfulAuthentication(
      ResultActions result, Long userId, String email) throws Exception {

    result
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.userId").value(userId))
        .andExpect(jsonPath("$.email").value(email))
        .andExpect(jsonPath("$.displayName").value(DISPLAY_NAME))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(
            resultAction -> assertThat(resultAction.getRequest().getSession(false)).isNull());
  }
}
