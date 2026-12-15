package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.token.RefreshTokenMetadata;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Repository
@RequiredArgsConstructor
public class RefreshTokenRepository {

  private static final String KEY_PREFIX = "auth:refresh-token:v1:";

  private static final Pattern HASH_PATTERN = Pattern.compile("[0-9a-f]{64}");

  private static final String MISSING_RESULT = "MISSING";

  private static final String FOUND_PREFIX = "FOUND:";

  private static final int MAXIMUM_JSON_LENGTH = 1024;

  private static final RedisScript<String> FIND_SCRIPT = createFindScript();

  private static final JsonMapper JSON_MAPPER =
      JsonMapper.builder()
          .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
          .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .build();

  private final StringRedisTemplate redisTemplate;

  public boolean save(String tokenHash, RefreshTokenMetadata metadata) {

    String key = createKey(tokenHash);

    Objects.requireNonNull(metadata, "Refresh token metadata must not be null.");

    String json = serialize(metadata);

    Boolean result = redisTemplate.opsForValue().setIfAbsent(key, json, metadata.ttl());

    if (result == null) {

      throw new IllegalStateException("Refresh token save returned no result.");
    }

    return result;
  }

  public Optional<RefreshTokenMetadata> find(String tokenHash) {

    String key = createKey(tokenHash);

    String result = redisTemplate.execute(FIND_SCRIPT, List.of(key));

    if (result == null) {

      throw new IllegalStateException("Refresh token lookup returned no result.");
    }

    if (MISSING_RESULT.equals(result)) {

      return Optional.empty();
    }

    if (!result.startsWith(FOUND_PREFIX)) {

      throw new IllegalStateException("Unexpected refresh token lookup result.");
    }

    String json = result.substring(FOUND_PREFIX.length());

    return Optional.of(deserialize(json));
  }

  public boolean delete(String tokenHash) {

    String key = createKey(tokenHash);

    Boolean result = redisTemplate.delete(key);

    if (result == null) {

      throw new IllegalStateException("Refresh token deletion returned no result.");
    }

    return result;
  }

  private static String createKey(String tokenHash) {

    if (tokenHash == null || !HASH_PATTERN.matcher(tokenHash).matches()) {

      throw new IllegalArgumentException(
          "Refresh token hash must contain 64 lowercase hexadecimal characters.");
    }

    return KEY_PREFIX + tokenHash;
  }

  private static String serialize(RefreshTokenMetadata metadata) {

    try {

      return JSON_MAPPER.writeValueAsString(
          Map.of(
              "userId", metadata.userId(),
              "familyId", metadata.familyId().toString(),
              "issuedAt", metadata.issuedAt().toString(),
              "expiresAt", metadata.expiresAt().toString()));

    } catch (JacksonException exception) {

      throw new IllegalStateException("Refresh token metadata serialization failed.");
    }
  }

  private static RefreshTokenMetadata deserialize(String json) {

    if (json.isBlank() || json.length() > MAXIMUM_JSON_LENGTH) {

      throw invalidMetadata();
    }

    try {

      JsonNode root = JSON_MAPPER.readTree(json);

      if (root == null || !root.isObject() || root.size() != 4) {

        throw invalidMetadata();
      }

      JsonNode userId = root.path("userId");

      JsonNode familyId = root.path("familyId");

      JsonNode issuedAt = root.path("issuedAt");

      JsonNode expiresAt = root.path("expiresAt");

      if (!userId.isIntegralNumber()
          || !userId.canConvertToLong()
          || !familyId.isString()
          || !issuedAt.isString()
          || !expiresAt.isString()) {

        throw invalidMetadata();
      }

      String familyIdValue = familyId.stringValue();

      UUID familyUuid = UUID.fromString(familyIdValue);

      if (!familyUuid.toString().equals(familyIdValue)) {

        throw invalidMetadata();
      }

      return new RefreshTokenMetadata(
          userId.longValue(),
          familyUuid,
          Instant.parse(issuedAt.stringValue()),
          Instant.parse(expiresAt.stringValue()));

    } catch (JacksonException | IllegalArgumentException | DateTimeException exception) {

      throw invalidMetadata();
    }
  }

  private static IllegalStateException invalidMetadata() {

    return new IllegalStateException("Invalid refresh token metadata.");
  }

  private static RedisScript<String> createFindScript() {

    DefaultRedisScript<String> script = new DefaultRedisScript<>();

    script.setLocation(new ClassPathResource("redis/find-refresh-token.lua"));

    script.setResultType(String.class);

    return script;
  }
}
