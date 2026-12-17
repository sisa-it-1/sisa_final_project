package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.global.security.AuthScope;
import com.sisa.global.security.TenantContext;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

final class RefreshTokenV3Codec {

  private static final String NO_TENANT_ID = "-";
  private static final int MAX_RECORD_LENGTH = 256;
  private static final Pattern HASH_PATTERN = Pattern.compile("[0-9a-f]{64}");
  private static final Pattern DECIMAL_PATTERN = Pattern.compile("0|[1-9][0-9]{0,18}");

  private RefreshTokenV3Codec() {}

  static String tokenKey(String hash) {
    if (hash == null || !HASH_PATTERN.matcher(hash).matches()) {
      throw new IllegalArgumentException("Invalid refresh token hash.");
    }
    return "auth:refresh-token:v3:" + hash;
  }

  static String familyKey(UUID familyId) {
    if (familyId == null) {
      throw new IllegalArgumentException("Token family ID must not be null.");
    }
    return "auth:refresh-family:v3:" + familyId;
  }

  static String encodeToken(RefreshTokenRecord token) {
    return String.join(
        "|",
        token.familyId().toString(),
        token.state().name(),
        Long.toString(token.issuedAt().toEpochMilli()),
        Long.toString(token.expiresAt().toEpochMilli()));
  }

  static String encodeFamily(RefreshTokenV3FamilyMetadata family) {
    return String.join(
        "|",
        Long.toString(family.userId()),
        family.familyId().toString(),
        family.status().name(),
        family.currentTokenHash(),
        Long.toString(family.createdAt().toEpochMilli()),
        Long.toString(family.expiresAt().toEpochMilli()),
        family.tenantContext().scope().name(),
        family.tenantContext().scope() == AuthScope.ACCOUNT
            ? NO_TENANT_ID
            : family.tenantContext().tenantId().toString());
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

  static RefreshTokenV3FamilyMetadata decodeFamily(String value) {
    try {
      String[] fields = split(value, 8);
      return new RefreshTokenV3FamilyMetadata(
          parseDecimal(fields[0]),
          parseUuid(fields[1]),
          RefreshTokenFamilyStatus.valueOf(fields[2]),
          fields[3],
          Instant.ofEpochMilli(parseDecimal(fields[4])),
          Instant.ofEpochMilli(parseDecimal(fields[5])),
          parseContext(fields[6], fields[7]));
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

  private static TenantContext parseContext(String scope, String tenantId) {

    return switch (scope) {
      case "ACCOUNT" -> {
        if (!NO_TENANT_ID.equals(tenantId)) {
          throw invalidRecord();
        }

        yield TenantContext.account();
      }

      case "TENANT" -> TenantContext.tenant(parseDecimal(tenantId));

      default -> throw invalidRecord();
    };
  }

  private static IllegalStateException invalidRecord() {
    return new IllegalStateException("Invalid refresh token v3 record.");
  }
}
