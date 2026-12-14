package com.sisa.domain.translation.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** AzureTranslationClient のテスト。偽のサーバーを使うため、APIキーなしで実行できる。 */
@DisplayName("Azure翻訳クライアントテスト")
class AzureTranslationClientTest {

  private static final String TRANSLATE_URL =
      "https://api.cognitive.microsofttranslator.com/translate?api-version=3.0&to=ko";

  private RestClient.Builder builder;
  private MockRestServiceServer server;
  private AzureTranslationClient client;

  // テストごとに偽のサーバーをつないだクライアントを新しく作る
  @BeforeEach
  void setUp() {
    builder = RestClient.builder();
    server = MockRestServiceServer.bindTo(builder).build();
    client = new AzureTranslationClient("test-key", "koreacentral", builder);
  }

  @Test
  @DisplayName("正常な応答なら翻訳結果を返す")
  void translateSuccess() {
    server
        .expect(requestTo(TRANSLATE_URL))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Ocp-Apim-Subscription-Key", "test-key"))
        .andExpect(header("Ocp-Apim-Subscription-Region", "koreacentral"))
        .andRespond(
            withSuccess(
                "[{\"translations\":[{\"text\":\"안녕하세요\",\"to\":\"ko\"}]}]",
                MediaType.APPLICATION_JSON));

    TranslationResult result = client.translate("こんにちは", Language.KO);

    assertThat(result.translatedText()).isEqualTo("안녕하세요");
    assertThat(result.targetLanguage()).isEqualTo(Language.KO);
    server.verify();
  }

  @Test
  @DisplayName("APIキーが未設定ならAzureを呼ばずにエラーになる")
  void missingApiKey() {
    AzureTranslationClient noKeyClient = new AzureTranslationClient("", "koreacentral", builder);

    assertThatThrownBy(() -> noKeyClient.translate("こんにちは", Language.KO))
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("errorCode", TranslationErrorCode.PROVIDER_UNAVAILABLE);
    // 偽のサーバーに何も期待していない = 1回も呼ばれていないことを確認する
    server.verify();
  }

  @Test
  @DisplayName("Azureが429を返したらRATE_LIMITEDになる")
  void tooManyRequests() {
    server.expect(requestTo(TRANSLATE_URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

    assertThatThrownBy(() -> client.translate("こんにちは", Language.KO))
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("errorCode", TranslationErrorCode.RATE_LIMITED);
  }

  @Test
  @DisplayName("Azureが500を返したらPROVIDER_UNAVAILABLEになる")
  void serverError() {
    server
        .expect(requestTo(TRANSLATE_URL))
        .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

    assertThatThrownBy(() -> client.translate("こんにちは", Language.KO))
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("errorCode", TranslationErrorCode.PROVIDER_UNAVAILABLE);
  }

  @Test
  @DisplayName("タイムアウトや通信エラーならPROVIDER_UNAVAILABLEになる")
  void timeout() {
    server
        .expect(requestTo(TRANSLATE_URL))
        .andRespond(withException(new SocketTimeoutException("timeout")));

    assertThatThrownBy(() -> client.translate("こんにちは", Language.KO))
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("errorCode", TranslationErrorCode.PROVIDER_UNAVAILABLE);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "[]",
        "[null]",
        "[{\"translations\":null}]",
        "[{\"translations\":[]}]",
        "[{\"translations\":[null]}]",
        "[{\"translations\":[{\"to\":\"ko\"}]}]",
        "[{\"translations\":[{\"text\":\"\",\"to\":\"ko\"}]}]",
        "[{\"translations\":[{\"text\":\"   \",\"to\":\"ko\"}]}]"
      })
  @DisplayName("異常な応答データならPROVIDER_UNAVAILABLEになる")
  void invalidResponse(String body) {
    server
        .expect(requestTo(TRANSLATE_URL))
        .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> client.translate("こんにちは", Language.KO))
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("errorCode", TranslationErrorCode.PROVIDER_UNAVAILABLE);
  }
}
