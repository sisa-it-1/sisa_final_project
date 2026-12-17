package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.global.security.TenantContext;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Refresh Token v3 Codec単体テスト")
class RefreshTokenV3CodecTest {

  private static final UUID ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
  private static final String HASH = "a".repeat(64);
  private static final Instant START = Instant.parse("2026-12-13T07:00:00.123Z");
  private static final Instant END = START.plusSeconds(60);

  @Test
  @DisplayName("TokenとFamilyのKeyを分離する")
  void createsKeys() {
    assertThat(RefreshTokenV3Codec.tokenKey(HASH)).isEqualTo("auth:refresh-token:v3:" + HASH);
    assertThat(RefreshTokenV3Codec.familyKey(ID)).isEqualTo("auth:refresh-family:v3:" + ID);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "invalid", "ABC"})
  @DisplayName("不正なToken Hashを拒否する")
  void rejectsHash(String hash) {
    assertThatThrownBy(() -> RefreshTokenV3Codec.tokenKey(hash))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("nullのFamily IDを拒否する")
  void rejectsNullFamily() {
    assertThatThrownBy(() -> RefreshTokenV3Codec.familyKey(null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("最大Long会員IDを精度損失なく復元する")
  void roundTripsFamily() {
    RefreshTokenV3FamilyMetadata family =
        new RefreshTokenV3FamilyMetadata(
            Long.MAX_VALUE,
            ID,
            RefreshTokenFamilyStatus.ACTIVE,
            HASH,
            START,
            END,
            TenantContext.account());
    String value = RefreshTokenV3Codec.encodeFamily(family);
    assertThat(value).startsWith("9223372036854775807|").endsWith("|ACCOUNT|-");
    assertThat(RefreshTokenV3Codec.decodeFamily(value)).isEqualTo(family);
  }

  @Test
  @DisplayName("使用済みTokenのミリ秒時刻を復元する")
  void roundTripsUsedToken() {
    RefreshTokenRecord token =
        new RefreshTokenRecord(ID, RefreshTokenState.USED, END.minusMillis(1), END);
    assertThat(RefreshTokenV3Codec.decodeToken(RefreshTokenV3Codec.encodeToken(token)))
        .isEqualTo(token);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"invalid", "a|b|c|d", "1|2|3|4|5"})
  @DisplayName("不正なToken Recordを拒否する")
  void rejectsMalformedToken(String value) {
    assertThatThrownBy(() -> RefreshTokenV3Codec.decodeToken(value))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }

  @Test
  @DisplayName("過大なRecordを拒否する")
  void rejectsOversizedRecord() {
    assertThatThrownBy(() -> RefreshTokenV3Codec.decodeToken("x".repeat(257)))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }

  @Test
  @DisplayName("非正規UUIDを拒否する")
  void rejectsNonCanonicalUuid() {
    String value =
        ID.toString().toUpperCase(java.util.Locale.ROOT)
            + "|ACTIVE|"
            + START.toEpochMilli()
            + "|"
            + END.toEpochMilli();
    assertThatThrownBy(() -> RefreshTokenV3Codec.decodeToken(value))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "-1", "01", "9223372036854775808", "1e3", "1.5"})
  @DisplayName("不正な会員IDを拒否する")
  void rejectsInvalidUserId(String userId) {
    String value =
        String.join(
            "|",
            userId,
            ID.toString(),
            "ACTIVE",
            HASH,
            Long.toString(START.toEpochMilli()),
            Long.toString(END.toEpochMilli()),
            "ACCOUNT",
            "-");
    assertThatThrownBy(() -> RefreshTokenV3Codec.decodeFamily(value))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }

  @ParameterizedTest
  @ValueSource(strings = {"01", "-1", "1e3", "9223372036854775808"})
  @DisplayName("不正な有効期限表現を拒否する")
  void rejectsInvalidExpiration(String value) {
    assertThatThrownBy(() -> RefreshTokenV3Codec.decodeExpiration(value))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }

  @ParameterizedTest
  @ValueSource(longs = {1L, Long.MAX_VALUE})
  @DisplayName("TENANT Scopeを精度損失なく復元する")
  void roundTripsTenantFamily(long tenantId) {

    RefreshTokenV3FamilyMetadata family =
        new RefreshTokenV3FamilyMetadata(
            Long.MAX_VALUE,
            ID,
            RefreshTokenFamilyStatus.ACTIVE,
            HASH,
            START,
            END,
            TenantContext.tenant(tenantId));

    String encoded = RefreshTokenV3Codec.encodeFamily(family);

    assertThat(encoded).endsWith("|TENANT|" + tenantId);

    assertThat(RefreshTokenV3Codec.decodeFamily(encoded)).isEqualTo(family);
  }

  @Test
  @DisplayName("失効済みFamilyの認証コンテキストを維持する")
  void roundTripsRevokedFamily() {

    RefreshTokenV3FamilyMetadata family =
        new RefreshTokenV3FamilyMetadata(
            1L, ID, RefreshTokenFamilyStatus.REVOKED, HASH, START, END, TenantContext.tenant(101L));

    assertThat(RefreshTokenV3Codec.decodeFamily(RefreshTokenV3Codec.encodeFamily(family)))
        .isEqualTo(family);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "ACCOUNT|1",
        "ACCOUNT|0",
        "ACCOUNT|",
        "ACCOUNT|null",
        "TENANT|-",
        "TENANT|0",
        "TENANT|-1",
        "TENANT|01",
        "TENANT|+1",
        "TENANT|1.0",
        "TENANT|1e3",
        "TENANT|9223372036854775808",
        "TENANT|１",
        "account|-",
        "UNKNOWN|-",
        "|-",
        "TENANT|",
        "ACCOUNT|-|extra"
      })
  @DisplayName("不正なScopeおよび会社IDの組み合わせを拒否する")
  void rejectsInvalidContexts(String contextFields) {

    String encoded = baseFamilyRecord() + "|" + contextFields;

    assertThatThrownBy(() -> RefreshTokenV3Codec.decodeFamily(encoded))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Invalid refresh token v3 record.")
        .hasNoCause();
  }

  @Test
  @DisplayName("旧v2 Family Recordをv3として使用できない")
  void rejectsLegacyFamily() {

    assertThatThrownBy(() -> RefreshTokenV3Codec.decodeFamily(baseFamilyRecord()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("Token Recordの基本形式を維持する")
  void preservesTokenRecordFormat() {

    RefreshTokenRecord token = new RefreshTokenRecord(ID, RefreshTokenState.ACTIVE, START, END);

    String expected =
        String.join(
            "|",
            ID.toString(),
            "ACTIVE",
            Long.toString(START.toEpochMilli()),
            Long.toString(END.toEpochMilli()));

    assertThat(RefreshTokenV3Codec.encodeToken(token)).isEqualTo(expected);

    assertThat(RefreshTokenV3Codec.decodeToken(expected)).isEqualTo(token);
  }

  private static String baseFamilyRecord() {

    return String.join(
        "|",
        "1",
        ID.toString(),
        "ACTIVE",
        HASH,
        Long.toString(START.toEpochMilli()),
        Long.toString(END.toEpochMilli()));
  }
}
