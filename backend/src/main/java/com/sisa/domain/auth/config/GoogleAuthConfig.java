package com.sisa.domain.auth.config;

import com.sisa.domain.auth.google.GoogleIdTokenVerifier;
import jakarta.validation.Validator;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestOperations;
import org.springframework.web.client.RestTemplate;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({GoogleAuthProperties.class, GoogleChallengeProperties.class})
public class GoogleAuthConfig {

  static final String GOOGLE_JWK_SET_URI = "https://www.googleapis.com/oauth2/v3/certs";

  @Bean
  public GoogleIdTokenVerifier googleIdTokenVerifier(
      GoogleAuthProperties properties, Validator validator, @Qualifier("jwtClock") Clock clock) {

    if (!Boolean.TRUE.equals(properties.enabled())) {

      return new GoogleIdTokenVerifier(properties, null, validator, clock);
    }

    SimpleClientHttpRequestFactory factory = createRequestFactory(properties);

    return new GoogleIdTokenVerifier(
        properties, createDecoder(new RestTemplate(factory), clock), validator, clock);
  }

  static SimpleClientHttpRequestFactory createRequestFactory(GoogleAuthProperties properties) {

    SimpleClientHttpRequestFactory factory =
        new SimpleClientHttpRequestFactory() {

          @Override
          protected void prepareConnection(HttpURLConnection connection, String method)
              throws IOException {

            super.prepareConnection(connection, method);

            connection.setInstanceFollowRedirects(false);
          }
        };

    factory.setConnectTimeout(Math.toIntExact(properties.connectTimeout().toMillis()));

    factory.setReadTimeout(Math.toIntExact(properties.readTimeout().toMillis()));

    return factory;
  }

  // Google専用Decoderを内部で保持し、既存のHS256 Decoderと分離する。
  static NimbusJwtDecoder createDecoder(RestOperations rest, Clock clock) {

    NimbusJwtDecoder decoder =
        NimbusJwtDecoder.withJwkSetUri(GOOGLE_JWK_SET_URI)
            .jwsAlgorithm(SignatureAlgorithm.RS256)
            .restOperations(rest)
            .build();

    JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ofSeconds(30));

    timestamps.setClock(clock);
    timestamps.setAllowEmptyExpiryClaim(false);

    decoder.setJwtValidator(timestamps);

    // 必須時刻の補完やIssuer・Subjectの暗黙変換を許可しない。
    MappedJwtClaimSetConverter converter =
        MappedJwtClaimSetConverter.withDefaults(
            Map.of(
                JwtClaimNames.ISS, value -> value,
                JwtClaimNames.SUB, value -> value));

    decoder.setClaimSetConverter(
        claims -> {
          if (claims.get(JwtClaimNames.IAT) == null
              || claims.get(JwtClaimNames.EXP) == null
              || !(claims.get(JwtClaimNames.ISS) instanceof String)
              || !(claims.get(JwtClaimNames.SUB) instanceof String)) {

            throw new BadJwtException("Required Google ID token claims are invalid.");
          }

          return converter.convert(claims);
        });

    return decoder;
  }
}
