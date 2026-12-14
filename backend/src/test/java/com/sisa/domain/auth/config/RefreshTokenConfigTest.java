package com.sisa.domain.auth.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig(classes = RefreshTokenConfig.class)
@TestPropertySource(properties = {"app.auth.refresh-token.ttl=7d"})
@DisplayName("Refresh Token設定の統合テスト")
class RefreshTokenConfigTest {

  @Autowired private ApplicationContext applicationContext;

  @Autowired private RefreshTokenProperties properties;

  @Autowired
  @Qualifier("refreshTokenSecureRandom") private SecureRandom secureRandom;

  @Test
  @DisplayName("Refresh Token設定を正常にバインドする")
  void bindsRefreshTokenProperties() {

    assertThat(properties.ttl()).isEqualTo(Duration.ofDays(7));

    assertThat(properties.isTtlValid()).isTrue();
  }

  @Test
  @DisplayName("Refresh Token専用のSecureRandom Beanを登録する")
  void registersSecureRandomBean() {

    assertThat(secureRandom).isNotNull();

    assertThat(applicationContext.getBean("refreshTokenSecureRandom")).isSameAs(secureRandom);
  }
}
