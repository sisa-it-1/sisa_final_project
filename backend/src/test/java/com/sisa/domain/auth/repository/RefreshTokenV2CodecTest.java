package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.token.RefreshTokenFamilyMetadata;
import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Refresh Token v2 Codec単体テスト")
class RefreshTokenV2CodecTest {

  private static final UUID ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
  private static final String HASH = "a".repeat(64);
  private static final Instant START = Instant.parse("2026-12-13T07:00:00.123Z");
  private static final Instant END = START.plusSeconds(60);

  @Test
  @DisplayName("TokenとFamilyのKeyを分離する")
  void createsKeys() {
    assertThat(RefreshTokenV2Codec.tokenKey(HASH)).isEqualTo("auth:refresh-token:v2:" + HASH);
    assertThat(RefreshTokenV2Codec.familyKey(ID)).isEqualTo("auth:refresh-family:v2:" + ID);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "invalid", "ABC"})
  @DisplayName("不正なToken Hashを拒否する")
  void rejectsHash(String hash) {
    assertThatThrownBy(() -> RefreshTokenV2Codec.tokenKey(hash))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("nullのFamily IDを拒否する")
  void rejectsNullFamily() {
    assertThatThrownBy(() -> RefreshTokenV2Codec.familyKey(null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("最大Long会員IDを精度損失なく復元する")
  void roundTripsFamily() {
    RefreshTokenFamilyMetadata family =
        new RefreshTokenFamilyMetadata(
            Long.MAX_VALUE, ID, RefreshTokenFamilyStatus.ACTIVE, HASH, START, END);
    String value = RefreshTokenV2Codec.encodeFamily(family);
    assertThat(value).startsWith("9223372036854775807|");
    assertThat(RefreshTokenV2Codec.decodeFamily(value)).isEqualTo(family);
  }

  @Test
  @DisplayName("使用済みTokenのミリ秒時刻を復元する")
  void roundTripsUsedToken() {
    RefreshTokenRecord token =
        new RefreshTokenRecord(ID, RefreshTokenState.USED, END.minusMillis(1), END);
    assertThat(RefreshTokenV2Codec.decodeToken(RefreshTokenV2Codec.encodeToken(token)))
        .isEqualTo(token);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"invalid", "a|b|c|d", "1|2|3|4|5"})
  @DisplayName("不正なToken Recordを拒否する")
  void rejectsMalformedToken(String value) {
    assertThatThrownBy(() -> RefreshTokenV2Codec.decodeToken(value))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }

  @Test
  @DisplayName("過大なRecordを拒否する")
  void rejectsOversizedRecord() {
    assertThatThrownBy(() -> RefreshTokenV2Codec.decodeToken("x".repeat(257)))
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
    assertThatThrownBy(() -> RefreshTokenV2Codec.decodeToken(value))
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
            Long.toString(END.toEpochMilli()));
    assertThatThrownBy(() -> RefreshTokenV2Codec.decodeFamily(value))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }

  @ParameterizedTest
  @ValueSource(strings = {"01", "-1", "1e3", "9223372036854775808"})
  @DisplayName("不正な有効期限表現を拒否する")
  void rejectsInvalidExpiration(String value) {
    assertThatThrownBy(() -> RefreshTokenV2Codec.decodeExpiration(value))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }
}
