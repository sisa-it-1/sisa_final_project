// 키 없이

package com.sisa.domain.translation;

// assertThat: "결과가 이거여야 한다"고 확인하는 도구 (AssertJ 라이브러리)
import static org.assertj.core.api.Assertions.assertThat;
// assertThatThrownBy: "오류가 나야 한다"고 확인하는 도구
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// @DisplayName
//   테스트 결과 창에 보이는 이름이에요. 팀장님 테스트처럼 일본어로 썼어요.
//   없으면 메서드 이름(convertsKoToKorean)이 그대로 보여요.
@DisplayName("翻訳対象言語テスト")
class LanguageTest {

  // @Test
  //   "이 메서드는 테스트예요"라는 표시예요. JUnit이 이 표시가 있는 것만 실행해요.
  @Test
  @DisplayName("ko を指定すると韓国語に変換される") // ko를 넣으면 한국어로 바뀐다
  void convertsKoToKorean() {
    // Language.from("ko")의 결과가 Language.KO와 같아야 통과
    assertThat(Language.from("ko")).isEqualTo(Language.KO);
  }

  @Test
  @DisplayName("大文字で指定しても変換される") // 대문자로 넣어도 바뀐다
  void ignoresUpperCase() {
    assertThat(Language.from("JA")).isEqualTo(Language.JA);
  }

  @Test
  @DisplayName("en を指定すると英語に変換される") // en을 넣으면 영어로 바뀐다
  void convertsEnToEnglish() {
    assertThat(Language.from("en")).isEqualTo(Language.EN);
  }

  @Test
  @DisplayName("対応していない言語はエラーになる") // 지원하지 않는 언어는 오류가 난다
  void rejectsUnsupportedLanguage() {
    // () -> ... 안의 코드를 실행했을 때 오류가 나야 통과
    assertThatThrownBy(() -> Language.from("fr"))
        .isInstanceOf(BusinessException.class) // 팀 공통 오류여야 하고
        .extracting("errorCode") // 그 안의 오류 종류를 꺼냈을 때
        .isEqualTo(TranslationErrorCode.LANGUAGE_UNSUPPORTED); // "지원 안 하는 언어"여야 해요
  }

  @Test
  @DisplayName("言語が空の場合はエラーになる") // 언어가 비어 있으면 오류가 난다
  void rejectsNull() {
    assertThatThrownBy(() -> Language.from(null)).isInstanceOf(BusinessException.class);
  }
}
