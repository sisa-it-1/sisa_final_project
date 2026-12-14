package com.sisa.domain.auth.config;

import java.security.SecureRandom;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RefreshTokenProperties.class)
public class RefreshTokenConfig {

  @Bean
  public SecureRandom refreshTokenSecureRandom() {

    return new SecureRandom();
  }
}
