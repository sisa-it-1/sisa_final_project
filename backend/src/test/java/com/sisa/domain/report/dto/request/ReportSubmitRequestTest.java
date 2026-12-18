package com.sisa.domain.report.dto.request;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 보고서 제출 요청 DTO의 유효성 검사 테스트 (RPT-API-04). */
class ReportSubmitRequestTest {

  private static ValidatorFactory validatorFactory;
  private static Validator validator;

  /** 테스트에 사용할 유효성 검사 객체를 생성한다. */
  @BeforeAll
  static void setUp() {
    validatorFactory = Validation.buildDefaultValidatorFactory();
    validator = validatorFactory.getValidator();
  }

  /** 테스트 종료 후 검사 객체의 자원을 해제한다. */
  @AfterAll
  static void tearDown() {
    validatorFactory.close();
  }

  @Test
  @DisplayName("정상적인 보고서 제출 요청은 검증을 통과한다")
  void validRequest() {
    ReportSubmitRequest request = new ReportSubmitRequest("업무를 완료했습니다.", List.of("801"), 1L);

    assertTrue(validator.validate(request).isEmpty());
  }

  @Test
  @DisplayName("메모가 비어 있으면 제출할 수 없다")
  void blankMemo() {
    ReportSubmitRequest request = new ReportSubmitRequest(" ", List.of("801"), 1L);

    assertFalse(validator.validate(request).isEmpty());
  }

  @Test
  @DisplayName("메모가 10000자를 초과하면 제출할 수 없다")
  void oversizedMemo() {
    ReportSubmitRequest request = new ReportSubmitRequest("가".repeat(10001), List.of("801"), 1L);

    assertFalse(validator.validate(request).isEmpty());
  }

  @Test
  @DisplayName("첨부파일이 없으면 제출할 수 없다")
  void emptyAttachments() {
    ReportSubmitRequest request = new ReportSubmitRequest("업무 완료", List.of(), 1L);

    assertFalse(validator.validate(request).isEmpty());
  }

  @Test
  @DisplayName("첨부파일이 3개를 초과하면 제출할 수 없다")
  void tooManyAttachments() {
    ReportSubmitRequest request =
        new ReportSubmitRequest("업무 완료", List.of("801", "802", "803", "804"), 1L);

    assertFalse(validator.validate(request).isEmpty());
  }

  @Test
  @DisplayName("첨부파일 ID가 숫자 형식이 아니면 제출할 수 없다")
  void invalidAttachmentId() {
    ReportSubmitRequest request = new ReportSubmitRequest("업무 완료", List.of("abc"), 1L);

    assertFalse(validator.validate(request).isEmpty());
  }

  @Test
  @DisplayName("업무 배정 버전이 누락되면 제출할 수 없다")
  void missingAssignmentVersion() {
    ReportSubmitRequest request = new ReportSubmitRequest("업무 완료", List.of("801"), null);

    assertFalse(validator.validate(request).isEmpty());
  }

  @Test
  @DisplayName("업무 배정 버전이 음수이면 제출할 수 없다")
  void negativeAssignmentVersion() {
    ReportSubmitRequest request = new ReportSubmitRequest("업무 완료", List.of("801"), -1L);

    assertFalse(validator.validate(request).isEmpty());
  }
}
