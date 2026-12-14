package com.sisa.domain.translation.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * 実際のAzure Translatorに接続するテスト。 環境変数 AZURE_TRANSLATOR_KEY があるときだけ実行され、ない場合はスキップされる。
 * 実際のAPIを呼び出すため、少量の使用量が発生する。
 */
@EnabledIfEnvironmentVariable(named = "AZURE_TRANSLATOR_KEY", matches = ".+")
@DisplayName("Azure翻訳クライアント実接続テスト")
class AzureTranslationClientIntegrationTest {

  @Test
  @DisplayName("実際のAzureで日本語を韓国語に翻訳できる")
  void translateWithRealAzure() {
    String key = System.getenv("AZURE_TRANSLATOR_KEY");
    String region = System.getenv().getOrDefault("AZURE_TRANSLATOR_REGION", "koreacentral");

    AzureTranslationClient client = new AzureTranslationClient(key, region);

    TranslationResult result = client.translate("こんにちは", Language.KO);

    assertThat(result.translatedText()).contains("안녕");
  }
}
