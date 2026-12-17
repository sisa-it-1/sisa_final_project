package com.sisa.domain.auth.config;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sisa.domain.auth.google.GoogleIdTokenVerifier;
import jakarta.validation.Validator;
import java.time.Clock;
import java.util.Date;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

@TestConfiguration(proxyBeanMethods = false)
public class GoogleLoginTestConfiguration {

  public static final String CLIENT_ID = "123-example.apps.googleusercontent.com";

  @Bean
  TestGoogleKeys testGoogleKeys(@Qualifier("jwtClock") Clock clock) throws Exception {
    return new TestGoogleKeys(clock);
  }

  // 本番と同じDecoder生成・Claim検証を使用し、公開鍵取得のHTTP応答のみ代替する。
  @Bean
  @Primary
  GoogleIdTokenVerifier integrationGoogleIdTokenVerifier(
      GoogleAuthProperties properties,
      Validator validator,
      @Qualifier("jwtClock") Clock clock,
      TestGoogleKeys keys) {
    return new GoogleIdTokenVerifier(
        properties, GoogleAuthConfig.createDecoder(keys.rest, clock), validator, clock);
  }

  public static final class TestGoogleKeys {
    private final Clock clock;
    private final RSAKey key;
    private final RSAKey wrongKey;
    private final RestTemplate rest = new RestTemplate();
    private final MockRestServiceServer server;

    private TestGoogleKeys(Clock clock) throws Exception {
      this.clock = clock;
      key = new RSAKeyGenerator(2048).keyID("google-integration-test").generate();
      wrongKey = new RSAKeyGenerator(2048).keyID(key.getKeyID()).generate();
      server = MockRestServiceServer.bindTo(rest).build();
      server
          .expect(ExpectedCount.manyTimes(), requestTo(GoogleAuthConfig.GOOGLE_JWK_SET_URI))
          .andRespond(
              withSuccess(new JWKSet(key.toPublicJWK()).toString(), MediaType.APPLICATION_JSON));
    }

    public String signed(String subject, String email, String nonce) throws Exception {
      return signed(subject, email, nonce, false, builder -> {});
    }

    public String signed(
        String subject,
        String email,
        String nonce,
        boolean invalidSignature,
        Consumer<JWTClaimsSet.Builder> customizer)
        throws Exception {
      var now = clock.instant();
      JWTClaimsSet.Builder claims =
          new JWTClaimsSet.Builder()
              .issuer("https://accounts.google.com")
              .audience(CLIENT_ID)
              .subject(subject)
              .issueTime(Date.from(now.minusSeconds(120)))
              .expirationTime(Date.from(now.plusSeconds(600)))
              .claim("email", email)
              .claim("email_verified", true)
              .claim("name", "Googleユーザー")
              .claim("nonce", nonce);
      customizer.accept(claims);
      RSAKey signingKey = invalidSignature ? wrongKey : key;
      SignedJWT jwt =
          new SignedJWT(
              new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(),
              claims.build());
      jwt.sign(new RSASSASigner(signingKey));
      return jwt.serialize();
    }

    public void verifyPublicKeyRequest() {
      server.verify();
    }

    public String expired(String subject, String email, String nonce) throws Exception {
      return signed(
          subject,
          email,
          nonce,
          false,
          claims -> claims.expirationTime(Date.from(clock.instant().minusSeconds(60))));
    }
  }
}
