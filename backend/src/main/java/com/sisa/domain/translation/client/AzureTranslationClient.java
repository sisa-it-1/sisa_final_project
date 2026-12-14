package com.sisa.domain.translation.client;

import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Azure Translator に翻訳を依頼するクライアント。 キーと地域は環境変数 AZURE_TRANSLATOR_KEY、AZURE_TRANSLATOR_REGION から読み込む。
 */
@Slf4j
@Component
public class AzureTranslationClient implements TranslationClient {

  private static final String BASE_URL = "https://api.cognitive.microsofttranslator.com";

  /** リクエストが多すぎる場合に Azure が返す HTTP ステータス */
  private static final int TOO_MANY_REQUESTS = 429;

  private final RestClient restClient;
  private final String apiKey;
  private final String region;

  /**
   * Spring が使うコンストラクタ。タイムアウトを設定した RestClient.Builder を作って渡す。
   *
   * @param apiKey Azure のキー。未設定の場合は空になり、翻訳時に PROVIDER_UNAVAILABLE となる
   * @param region Azure リソースの地域(デフォルト: koreacentral)
   */
  @Autowired
  public AzureTranslationClient(
      @Value("${AZURE_TRANSLATOR_KEY:}") String apiKey,
      @Value("${AZURE_TRANSLATOR_REGION:koreacentral}") String region) {
    this(apiKey, region, RestClient.builder().requestFactory(createRequestFactory()));
  }

  /** テスト用コンストラクタ。偽のサーバーにつないだ Builder を受け取れるようにする。 */
  AzureTranslationClient(String apiKey, String region, RestClient.Builder builder) {
    this.apiKey = apiKey;
    this.region = region;
    this.restClient = builder.baseUrl(BASE_URL).build();
  }

  /** 応答が遅い場合に長く待たないよう、接続3秒・応答5秒に制限する */
  private static SimpleClientHttpRequestFactory createRequestFactory() {
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(Duration.ofSeconds(3));
    factory.setReadTimeout(Duration.ofSeconds(5));
    return factory;
  }

  @Override
  public TranslationResult translate(String text, Language targetLanguage) {
    // キーがない場合は Azure を呼ばずに失敗とする
    if (apiKey == null || apiKey.isBlank()) {
      throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);
    }

    try {
      AzureResponse[] response =
          restClient
              .post()
              .uri(
                  uriBuilder ->
                      uriBuilder
                          .path("/translate")
                          .queryParam("api-version", "3.0")
                          .queryParam("to", targetLanguage.getCode())
                          .build())
              .header("Ocp-Apim-Subscription-Key", apiKey)
              .header("Ocp-Apim-Subscription-Region", region)
              .contentType(MediaType.APPLICATION_JSON)
              // リクエスト本文: [{"Text": "翻訳する文章"}]
              .body(List.of(Map.of("Text", text)))
              .retrieve()
              .body(AzureResponse[].class);

      // 応答: [{"translations": [{"text": "翻訳文", "to": "ko"}]}]
      // 1層目: 応答の配列と、その最初の要素を確認する
      if (response == null || response.length == 0 || response[0] == null) {
        log.warn("Azure Translator returned an empty response");
        throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);
      }

      // 2層目: translations のリストと、その最初の要素を確認する
      List<AzureTranslation> translations = response[0].translations();
      if (translations == null || translations.isEmpty() || translations.get(0) == null) {
        log.warn("Azure Translator returned an empty response");
        throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);
      }

      // 3層目: 翻訳文が空でないかを確認する
      String translatedText = translations.get(0).text();
      if (translatedText == null || translatedText.isBlank()) {
        log.warn("Azure Translator returned an empty response");
        throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);
      }

      return new TranslationResult(translatedText, targetLanguage);

    } catch (RestClientResponseException e) {
      log.warn("Azure Translator request failed: status={}", e.getStatusCode().value());
      // 429 は時間をおけば再試行できるため、他のエラーと区別する
      if (e.getStatusCode().value() == TOO_MANY_REQUESTS) {
        throw new BusinessException(TranslationErrorCode.RATE_LIMITED);
      }
      throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);

    } catch (RestClientException e) {
      log.warn("Azure Translator request failed: {}", e.getClass().getSimpleName());
      // タイムアウトや通信エラーなど、応答を受け取れなかった場合
      throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);
    }
  }

  /** Azure の応答 JSON を受け取るための型(このクラス内でのみ使用) */
  record AzureResponse(List<AzureTranslation> translations) {}

  record AzureTranslation(String text, String to) {}
}
