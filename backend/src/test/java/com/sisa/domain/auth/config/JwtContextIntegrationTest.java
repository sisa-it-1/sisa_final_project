package com.sisa.domain.auth.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.IssuedAccessToken;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.global.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig(classes = {JwtConfig.class, JwtTokenProvider.class})
@TestPropertySource(
    properties = {
      "app.auth.jwt.secret=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
      "app.auth.jwt.issuer=tsunagu-work-test",
      "app.auth.jwt.audience=tsunagu-work-api-test",
      "app.auth.jwt.access-token-ttl=15m",
      "app.auth.jwt.clock-skew=30s"
    })
@DisplayName("JWT Spring Context統合テスト")
class JwtContextIntegrationTest {

  @Autowired private ApplicationContext applicationContext;

  @Autowired private JwtProperties properties;

  @Autowired
  @Qualifier("jwtClock") private Clock clock;

  @Autowired
  @Qualifier("jwtSecretKey") private SecretKey secretKey;

  @Autowired
  @Qualifier("jwtEncoder") private JwtEncoder encoder;

  @Autowired
  @Qualifier("jwtDecoder") private JwtDecoder decoder;

  @Autowired private JwtTokenProvider provider;

  @Test
  @DisplayName("JWT関連Beanを正常に登録する")
  void registersJwtBeans() {

    assertThat(applicationContext.getBean("jwtClock")).isSameAs(clock);

    assertThat(applicationContext.getBean("jwtSecretKey")).isSameAs(secretKey);

    assertThat(applicationContext.getBean("jwtEncoder")).isSameAs(encoder);

    assertThat(applicationContext.getBean("jwtDecoder")).isSameAs(decoder);

    assertThat(applicationContext.getBean(JwtTokenProvider.class)).isSameAs(provider);
  }

  @Test
  @DisplayName("JWT設定を正常にバインドする")
  void bindsJwtProperties() {

    assertThat(properties.issuer()).isEqualTo("tsunagu-work-test");

    assertThat(properties.audience()).isEqualTo("tsunagu-work-api-test");

    assertThat(properties.accessTokenTtl()).isEqualTo(Duration.ofMinutes(15));

    assertThat(properties.clockSkew()).isEqualTo(Duration.ofSeconds(30));

    assertThat(properties.isSecretValid()).isTrue();
  }

  @Test
  @DisplayName("HS256用の秘密鍵とUTC Clockを登録する")
  void createsSecretKeyAndClock() {

    assertThat(secretKey.getAlgorithm()).isEqualTo("HmacSHA256");

    assertThat(secretKey.getEncoded()).hasSize(32);

    assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
  }

  @Test
  @DisplayName("Spring Beanを使用してJWTを発行および検証する")
  void issuesAndVerifiesTokenUsingSpringBeans() {

    IssuedAccessToken issued =
        provider.issueAccessToken(
            1L,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    VerifiedAccessToken verified = provider.verifyAccessToken(issued.tokenValue());

    assertThat(verified.userId()).isEqualTo(1L);

    assertThat(verified.issuedAt()).isEqualTo(issued.issuedAt());

    assertThat(verified.expiresAt()).isEqualTo(issued.expiresAt());

    assertThat(issued.expiresInSeconds()).isEqualTo(900);

    assertThat(verified.tokenId()).isNotBlank();
  }

  @Test
  @DisplayName("JWT設定の文字列表現に秘密鍵を含めない")
  void hidesSecretInConfiguration() {

    assertThat(properties.toString())
        .contains("secret=REDACTED")
        .doesNotContain(properties.secret());
  }
}
