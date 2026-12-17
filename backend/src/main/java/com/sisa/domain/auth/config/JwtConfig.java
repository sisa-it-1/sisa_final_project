package com.sisa.domain.auth.config;

import com.nimbusds.jose.JWSObject;
import com.sisa.domain.auth.jwt.AccessTokenClaimsValidator;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import java.text.ParseException;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(JwtProperties.class)
public class JwtConfig {

  @Bean
  public Clock jwtClock() {

    return Clock.systemUTC();
  }

  @Bean
  public SecretKey jwtSecretKey(JwtProperties properties) {

    byte[] decodedKey = Base64.getDecoder().decode(properties.secret());

    return new SecretKeySpec(decodedKey, "HmacSHA256");
  }

  @Bean
  public JwtEncoder jwtEncoder(@Qualifier("jwtSecretKey") SecretKey secretKey) {

    return NimbusJwtEncoder.withSecretKey(secretKey).algorithm(MacAlgorithm.HS256).build();
  }

  @Bean
  public JwtDecoder jwtDecoder(
      @Qualifier("jwtSecretKey") SecretKey secretKey,
      JwtProperties properties,
      @Qualifier("jwtClock") Clock clock) {

    NimbusJwtDecoder decoder =
        NimbusJwtDecoder.withSecretKey(secretKey).macAlgorithm(MacAlgorithm.HS256).build();

    JwtTimestampValidator timestampValidator = new JwtTimestampValidator(properties.clockSkew());

    timestampValidator.setClock(clock);
    timestampValidator.setAllowEmptyExpiryClaim(false);

    AccessTokenClaimsValidator claimsValidator = new AccessTokenClaimsValidator(properties, clock);

    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(timestampValidator, claimsValidator));

    MappedJwtClaimSetConverter defaultConverter = MappedJwtClaimSetConverter.withDefaults(Map.of());

    decoder.setClaimSetConverter(
        claims -> {
          if (claims.get(JwtClaimNames.IAT) == null || claims.get(JwtClaimNames.EXP) == null) {

            throw new BadJwtException("Required JWT timestamp claim is missing.");
          }

          return defaultConverter.convert(claims);
        });

    return tokenValue -> {
      Jwt jwt = decoder.decode(tokenValue);

      // Claim変換時のnull除去などによる検証漏れを防ぐため、
      // 署名検証済みJWTの元のPayloadも確認する。
      try {

        AccessTokenContext.fromClaims(JWSObject.parse(tokenValue).getPayload().toJSONObject());

      } catch (ParseException | IllegalArgumentException exception) {

        throw new BadJwtException("Invalid access token context.");
      }

      return jwt;
    };
  }
}
