package com.sisa.domain.auth.service;

import com.sisa.domain.auth.config.GoogleAuthProperties;
import com.sisa.domain.auth.config.GoogleChallengeProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.google.GoogleChallenge;
import com.sisa.domain.auth.google.GoogleChallengeCookie;
import com.sisa.domain.auth.google.GoogleChallengePurpose;
import com.sisa.domain.auth.google.GoogleChallengeSecrets;
import com.sisa.domain.auth.repository.GoogleChallengeRepository;
import com.sisa.global.error.BusinessException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.channels.ClosedChannelException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class GoogleChallengeService {

  private final GoogleAuthProperties authProperties;

  private final GoogleChallengeProperties challengeProperties;

  private final GoogleChallengeSecrets secrets;

  private final GoogleChallengeCookie cookies;

  private final GoogleChallengeRepository repository;

  // Googleログイン用Challengeを発行する。
  public GoogleChallenge issue() {

    requireEnabled();

    try {

      String challengeId = secrets.generate();

      String nonce = secrets.generate();

      String challengeIdHash = secrets.hash(challengeId);

      String nonceHash = secrets.hash(nonce);

      ResponseCookie cookie = cookies.create(challengeId);

      GoogleChallenge challenge =
          new GoogleChallenge(nonce, challengeProperties.ttl().toSeconds(), cookie);

      boolean saved =
          repository.save(
              challengeIdHash, nonceHash, GoogleChallengePurpose.LOGIN, challengeProperties.ttl());

      if (!saved) {

        throw new IllegalStateException("Google challenge ID already exists.");
      }

      return challenge;

    } catch (RuntimeException exception) {

      throw translateFailure(exception, "issue");
    }
  }

  // 署名検証済みID TokenのNonceとCookieを照合し、
  // 一致するChallengeのみを一回限りで消費する。
  public void consume(String challengeId, String nonce) {

    requireEnabled();

    if (!GoogleChallengeSecrets.isValid(challengeId) || !GoogleChallengeSecrets.isValid(nonce)) {

      throw invalidChallenge();
    }

    boolean consumed;

    try {

      String challengeIdHash = secrets.hash(challengeId);

      String nonceHash = secrets.hash(nonce);

      consumed = repository.consume(challengeIdHash, nonceHash, GoogleChallengePurpose.LOGIN);

    } catch (RuntimeException exception) {

      throw translateFailure(exception, "consume");
    }

    if (!consumed) {

      throw invalidChallenge();
    }
  }

  private void requireEnabled() {

    if (!Boolean.TRUE.equals(authProperties.enabled())) {

      throw new BusinessException(AuthErrorCode.GOOGLE_AUTH_DISABLED);
    }
  }

  private static BusinessException invalidChallenge() {

    return new BusinessException(AuthErrorCode.GOOGLE_CHALLENGE_INVALID);
  }

  private static BusinessException translateFailure(RuntimeException exception, String operation) {

    if (isRedisInfrastructureFailure(exception)) {

      log.warn(
          "Google challenge Redis infrastructure failure. " + "Operation: {}, exception type: {}",
          operation,
          exception.getClass().getSimpleName());

      return new BusinessException(AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE);
    }

    log.error(
        "Google challenge operation failed. " + "Operation: {}, exception type: {}",
        operation,
        exception.getClass().getSimpleName());

    return new BusinessException(AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED);
  }

  private static boolean isRedisInfrastructureFailure(RuntimeException exception) {

    if (exception instanceof RedisConnectionFailureException
        || exception instanceof QueryTimeoutException) {

      return true;
    }

    if (exception instanceof RedisSystemException systemException) {

      return systemException.contains(SocketException.class)
          || systemException.contains(SocketTimeoutException.class)
          || systemException.contains(ClosedChannelException.class)
          || systemException.contains(RedisConnectionFailureException.class)
          || systemException.contains(QueryTimeoutException.class);
    }

    return false;
  }
}
