package com.sisa.domain.translation.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "AZURE_TRANSLATOR_KEY", matches = ".+") // ①
@DisplayName("Azure翻訳クライアント実接続テスト")
class AzureTranslationClientIntegrationTest {

  @Test // ②
  @DisplayName("実際のAzureで日本語を韓国語に翻訳できる")
  void translateWithRealAzure() {
    String key = System.getenv("AZURE_TRANSLATOR_KEY"); // ③④
    String region = System.getenv().getOrDefault("AZURE_TRANSLATOR_REGION", "koreacentral"); // ⑤

    AzureTranslationClient client = new AzureTranslationClient(key, region); // ⑥⑦

    TranslationResult result = client.translate("こんにちは", Language.KO); // ⑧

    assertThat(result.translatedText()).contains("안녕"); // ⑨
  }
}
