package com.sisa.domain.auth.google;

import com.nimbusds.jose.RemoteKeySourceException;
import com.sisa.domain.auth.config.GoogleAuthProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.user.entity.User;
import com.sisa.global.error.BusinessException;
import jakarta.validation.Validator;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.client.RestClientException;

@Slf4j
public class GoogleIdTokenVerifier {

  private static final int MAX_TOKEN_LENGTH = 8192;
  private static final String DEFAULT_DISPLAY_NAME = "Google User";
  private final GoogleAuthProperties properties;
  private final JwtDecoder decoder;
  private final Validator validator;
  private final Clock clock;

  public GoogleIdTokenVerifier(
      GoogleAuthProperties properties, JwtDecoder decoder, Validator validator, Clock clock) {
    this.properties = Objects.requireNonNull(properties);
    this.decoder =
        Boolean.TRUE.equals(properties.enabled()) ? Objects.requireNonNull(decoder) : decoder;
    this.validator = Objects.requireNonNull(validator);
    this.clock = Objects.requireNonNull(clock);
  }

  // 署名とClaimを確認する。Nonceの照合・消費は後続のChallenge処理で行う。
  // この結果だけでログインセッションを発行してはならない。
  public GoogleIdentity verify(String credential) {
    if (!Boolean.TRUE.equals(properties.enabled())) {
      throw new BusinessException(AuthErrorCode.GOOGLE_AUTH_DISABLED);
    }
    if (credential == null
        || credential.length() > MAX_TOKEN_LENGTH
        || !credential.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")) {
      throw invalidToken();
    }

    try {
      return toIdentity(decoder.decode(credential));
    } catch (BusinessException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      if (isKeySourceFailure(exception)) {
        log.warn(
            "Google public key retrieval failed. Exception type: {}",
            exception.getClass().getSimpleName());
        throw new BusinessException(AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE);
      }
      if (exception instanceof BadJwtException) {
        throw invalidToken();
      }
      log.error(
          "Unexpected Google token validation failure. Exception type: {}",
          exception.getClass().getSimpleName());
      throw new BusinessException(AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED);
    }
  }

  private GoogleIdentity toIdentity(Jwt jwt) {
    Map<String, Object> claims = jwt.getClaims();
    Object issuer = claims.get("iss");
    if (!"RS256".equals(jwt.getHeaders().get("alg"))
        || !("https://accounts.google.com".equals(issuer) || "accounts.google.com".equals(issuer))
        || !List.of(properties.clientId()).equals(jwt.getAudience())
        || (claims.containsKey("azp") && !properties.clientId().equals(claims.get("azp")))
        || !validTime(jwt)
        || !Boolean.TRUE.equals(claims.get("email_verified"))) {
      throw invalidToken();
    }

    String subject = requiredString(claims.get("sub"));
    String rawEmail = requiredString(claims.get("email"));
    String nonce = requiredString(claims.get("nonce"));
    if (!rawEmail.matches("[\\x21-\\x7E]{1,254}")) {
      throw invalidToken();
    }
    String email = User.normalizeEmail(rawEmail);
    if (!email.endsWith("@gmail.com") && !validHostedDomain(claims.get("hd"))) {
      throw invalidToken();
    }
    GoogleIdentity identity =
        new GoogleIdentity(subject, email, displayName(claims.get("name")), nonce);
    if (!validator.validate(identity).isEmpty()) {
      throw invalidToken();
    }
    return identity;
  }

  private boolean validTime(Jwt jwt) {
    Instant now = clock.instant();
    Instant issued = jwt.getIssuedAt();
    Instant expiry = jwt.getExpiresAt();
    Instant notBefore = jwt.getNotBefore();
    return issued != null
        && expiry != null
        && expiry.isAfter(issued)
        && expiry.isAfter(now)
        && !issued.isAfter(now.plusSeconds(30))
        && (notBefore == null
            || (!notBefore.isAfter(now.plusSeconds(30)) && notBefore.isBefore(expiry)));
  }

  private static String requiredString(Object value) {
    if (!(value instanceof String text) || text.isBlank()) {
      throw invalidToken();
    }
    return text;
  }

  private static boolean validHostedDomain(Object value) {
    return value instanceof String domain
        && domain.length() <= 253
        && domain.matches(
            "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+");
  }

  private static String displayName(Object value) {
    if (!(value instanceof String name)) {
      return DEFAULT_DISPLAY_NAME;
    }
    String normalized = name.strip();
    if (normalized.isBlank()
        || normalized.length() > 100
        || normalized
            .codePoints()
            .anyMatch(c -> Character.isISOControl(c) || (c >= 0xD800 && c <= 0xDFFF))) {
      return DEFAULT_DISPLAY_NAME;
    }
    return normalized;
  }

  private static boolean isKeySourceFailure(Throwable error) {
    for (int depth = 0; error != null && depth < 16; depth++, error = error.getCause()) {
      if (error instanceof RemoteKeySourceException || error instanceof RestClientException) {
        return true;
      }
    }
    return false;
  }

  private static BusinessException invalidToken() {
    return new BusinessException(AuthErrorCode.GOOGLE_ID_TOKEN_INVALID);
  }
}
