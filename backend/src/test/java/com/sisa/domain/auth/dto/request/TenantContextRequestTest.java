package com.sisa.domain.auth.dto.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

@DisplayName("会社選択リクエストの入力検証テスト")
class TenantContextRequestTest {

  private final ObjectMapper objectMapper = new ObjectMapper();

  @ParameterizedTest
  @ValueSource(strings = {"1", "101", "9007199254740993", "9223372036854775807"})
  @DisplayName("正のLongの正規JSON文字列を受け入れる")
  void acceptsCanonicalString(String value) throws Exception {
    TenantContextRequest request = read("\"" + value + "\"");

    assertThat(request.requireTenantId()).isEqualTo(Long.valueOf(value));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "101",
        "0",
        "-1",
        "1.0",
        "1e3",
        "true",
        "false",
        "null",
        "[]",
        "{}",
        "\"\"",
        "\"0\"",
        "\"001\"",
        "\"-1\"",
        "\"+1\"",
        "\" 101 \"",
        "\"1.0\"",
        "\"1e3\"",
        "\"9223372036854775808\"",
        "\"１２３\""
      })
  @DisplayName("不正なJSON型・形式・範囲を拒否する")
  void rejectsInvalidValue(String jsonValue) throws Exception {
    assertInvalid(read(jsonValue));
  }

  @Test
  @DisplayName("会社IDの欠落を拒否する")
  void rejectsMissingTenantId() throws Exception {
    assertInvalid(objectMapper.readValue("{}", TenantContextRequest.class));
  }

  @Test
  @DisplayName("Javaからのnull入力も拒否する")
  void rejectsNullNode() {
    assertInvalid(new TenantContextRequest(null));
  }

  @Test
  @DisplayName("文字列表現に入力値を含めない")
  void redactsInput() throws Exception {
    assertThat(read("\"123456789\"").toString()).isEqualTo("TenantContextRequest[REDACTED]");
  }

  private TenantContextRequest read(String value) throws Exception {
    return objectMapper.readValue("{\"tenantId\":" + value + "}", TenantContextRequest.class);
  }

  private static void assertInvalid(TenantContextRequest request) {
    assertThatThrownBy(request::requireTenantId)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(CommonErrorCode.INVALID_REQUEST));
  }
}
