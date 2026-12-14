package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.token.RefreshTokenFamilyMetadata;
import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

final class RefreshTokenV2Codec {

  private static final int MAX_RECORD_LENGTH = 256;
  private static final Pattern HASH_PATTERN = Pattern.compile("[0-9a-f]{64}");
  private static final Pattern DECIMAL_PATTERN = Pattern.compile("0|[1-9][0-9]{0,18}");

  private RefreshTokenV2Codec() {}

  static String tokenKey(String hash) {
    if (hash == null || !HASH_PATTERN.matcher(hash).matches()) {
      throw new IllegalArgumentException("Invalid refresh token hash.");
    }
    return "auth:refresh-token:v2:" + hash;
  }

  static String familyKey(UUID familyId) {
    if (familyId == null) {
      throw new IllegalArgumentException("Token family ID must not be null.");
    }
    return "auth:refresh-family:v2:" + familyId;
  }

  static String encodeToken(RefreshTokenRecord token) {
    return String.join(
        "|",
        token.familyId().toString(),
        token.state().name(),
        Long.toString(token.issuedAt().toEpochMilli()),
        Long.toString(token.expiresAt().toEpochMilli()));
  }

  static String encodeFamily(RefreshTokenFamilyMetadata family) {
    return String.join(
        "|",
        Long.toString(family.userId()),
        family.familyId().toString(),
        family.status().name(),
        family.currentTokenHash(),
        Long.toString(family.createdAt().toEpochMilli()),
        Long.toString(family.expiresAt().toEpochMilli()));
  }

  static RefreshTokenRecord decodeToken(String value) {
    try {
      String[] fields = split(value, 4);
      return new RefreshTokenRecord(
          parseUuid(fields[0]),
          RefreshTokenState.valueOf(fields[1]),
          Instant.ofEpochMilli(parseDecimal(fields[2])),
          Instant.ofEpochMilli(parseDecimal(fields[3])));
    } catch (IllegalArgumentException exception) {
      throw invalidRecord();
    }
  }

  static RefreshTokenFamilyMetadata decodeFamily(String value) {
    try {
      String[] fields = split(value, 6);
      return new RefreshTokenFamilyMetadata(
          parseDecimal(fields[0]),
          parseUuid(fields[1]),
          RefreshTokenFamilyStatus.valueOf(fields[2]),
          fields[3],
          Instant.ofEpochMilli(parseDecimal(fields[4])),
          Instant.ofEpochMilli(parseDecimal(fields[5])));
    } catch (IllegalArgumentException exception) {
      throw invalidRecord();
    }
  }

  static long decodeExpiration(String value) {
    try {
      return parseDecimal(value);
    } catch (IllegalArgumentException exception) {
      throw invalidRecord();
    }
  }

  private static String[] split(String value, int expectedLength) {
    if (value == null || value.isEmpty() || value.length() > MAX_RECORD_LENGTH) {
      throw invalidRecord();
    }
    String[] fields = value.split("\\|", -1);
    if (fields.length != expectedLength) {
      throw invalidRecord();
    }
    return fields;
  }

  private static UUID parseUuid(String value) {
    UUID uuid = UUID.fromString(value);
    if (!uuid.toString().equals(value)) {
      throw invalidRecord();
    }
    return uuid;
  }

  private static long parseDecimal(String value) {
    if (value == null || !DECIMAL_PATTERN.matcher(value).matches()) {
      throw invalidRecord();
    }
    return Long.parseLong(value);
  }

  private static IllegalStateException invalidRecord() {
    return new IllegalStateException("Invalid refresh token v2 record.");
  }
}
