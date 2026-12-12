package com.sisa.domain.translation.client;

import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

// 진짜 Azure Translator를 부르는 번역기예요.
// @Component: Spring이 이 클래스를 자동으로 만들어서 TranslationService에 넣어 줘요.
@Component
public class AzureTranslationClient implements TranslationClient {

  // Azure Translator의 기본 주소예요 (Postman에서 썼던 주소와 같아요)
  private static final String BASE_URL = "https://api.cognitive.microsofttranslator.com";

  // Azure가 "요청이 너무 많다"고 할 때 쓰는 HTTP 상태 번호예요
  private static final int TOO_MANY_REQUESTS = 429;

  // 외부 API에 HTTP 요청을 보내는 Spring 도구예요
  private final RestClient restClient;
  private final String apiKey;
  private final String region;

  // @Value: 환경 변수 값을 읽어 와요. .env → compose.yaml → 여기로 전달돼요.
  // ":" 뒤는 값이 없을 때의 기본값이에요. 키가 없으면 빈 값이 돼서 앱이 시작은 돼요.
  public AzureTranslationClient(
      @Value("${AZURE_TRANSLATOR_KEY:}") String apiKey,
      @Value("${AZURE_TRANSLATOR_REGION:koreacentral}") String region) {
    this.apiKey = apiKey;
    this.region = region;

    // 타임아웃: Azure가 응답이 없을 때 무한정 기다리지 않게 해요
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(Duration.ofSeconds(3)); // 연결까지 최대 3초
    factory.setReadTimeout(Duration.ofSeconds(5)); // 응답까지 최대 5초

    this.restClient = RestClient.builder().baseUrl(BASE_URL).requestFactory(factory).build();
  }

  @Override
  public TranslationResult translate(String text, Language targetLanguage) {
    // 키가 설정되지 않았으면 Azure를 부를 수 없으니 바로 실패 처리해요
    if (apiKey == null || apiKey.isBlank()) {
      throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);
    }

    try {
      // Postman에서 보냈던 요청과 똑같은 모양으로 보내요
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
              // 요청 본문: [{"Text": "번역할 글"}]
              .body(List.of(Map.of("Text", text)))
              .retrieve()
              // 응답 JSON을 아래 record 모양으로 바꿔서 받아요
              .body(AzureResponse[].class);

      // 응답이 비어 있으면 Azure 쪽 문제로 보고 실패 처리해요
      if (response == null
          || response.length == 0
          || response[0].translations() == null
          || response[0].translations().isEmpty()) {
        throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);
      }

      // 응답: [{"translations": [{"text": "번역문", "to": "ko"}]}] 에서 text만 꺼내요
      return new TranslationResult(response[0].translations().get(0).text(), targetLanguage);

    } catch (RestClientResponseException e) {
      // Azure가 오류 응답을 보낸 경우 (예: 401 키 오류, 429 요청 과다, 500 서버 오류)
      if (e.getStatusCode().value() == TOO_MANY_REQUESTS) {
        throw new BusinessException(TranslationErrorCode.RATE_LIMITED);
      }
      throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);

    } catch (RestClientException e) {
      // 응답 자체를 못 받은 경우 (타임아웃, 인터넷 끊김 등)
      throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);
    }
  }

  // Azure 응답 JSON의 모양을 그대로 옮긴 record예요
  // record: 값을 담기만 하는 간단한 클래스를 한 줄로 만드는 Java 문법이에요
  record AzureResponse(List<AzureTranslation> translations) {}

  record AzureTranslation(String text, String to) {}
}
