package com.sisa.domain.report.dto.request;

import static org.junit.jupiter.api.Assertions.*;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 업무 보고서 승인 및 반려 요청 DTO의 유효성을 검증한다. */
class ReportReviewRequestTest {

  private static ValidatorFactory validatorFactory;
  private static Validator validator;

  /** 테스트 실행 전에 유효성 검사 객체를 생성한다. */
  @BeforeAll
  static void setUp() {

    validatorFactory = Validation.buildDefaultValidatorFactory();

    validator = validatorFactory.getValidator();
  }

  /** 모든 테스트가 완료되면 사용한 자원을 해제한다. */
  @AfterAll
  static void tearDown() {

    validatorFactory.close();
  }

  // ==========================
  // 보고서 승인 요청 테스트
  // ==========================

  @Test
  @DisplayName("정상적인 승인 요청은 유효성 검사를 통과한다")
  void validApproveRequest() {

    ReportApproveRequest request = new ReportApproveRequest(1L);

    assertTrue(validator.validate(request).isEmpty());
  }

  @Test
  @DisplayName("보고서 버전이 0이어도 승인 요청이 가능하다")
  void zeroApproveVersion() {

    // 최초 생성된 보고서의 버전은 0일 수 있다.
    ReportApproveRequest request = new ReportApproveRequest(0L);

    assertTrue(validator.validate(request).isEmpty());
  }

  @Test
  @DisplayName("보고서 버전이 누락되면 승인할 수 없다")
  void missingApproveVersion() {

    ReportApproveRequest request = new ReportApproveRequest(null);

    assertViolation(request, "version");
  }

  @Test
  @DisplayName("보고서 버전이 음수이면 승인할 수 없다")
  void negativeApproveVersion() {

    ReportApproveRequest request = new ReportApproveRequest(-1L);

    assertViolation(request, "version");
  }

  // ==========================
  // 보고서 반려 요청 테스트
  // ==========================

  @Test
  @DisplayName("정상적인 반려 요청은 유효성 검사를 통과한다")
  void validRejectRequest() {

    ReportRejectRequest request = new ReportRejectRequest("사진을 다시 확인해 주세요.", 1L);

    assertTrue(validator.validate(request).isEmpty());
  }

  @Test
  @DisplayName("반려 사유가 누락되면 반려할 수 없다")
  void missingRejectReason() {

    ReportRejectRequest request = new ReportRejectRequest(null, 0L);

    assertViolation(request, "reason");
  }

  @Test
  @DisplayName("반려 사유가 빈 문자열이면 반려할 수 없다")
  void emptyRejectReason() {

    ReportRejectRequest request = new ReportRejectRequest("", 0L);

    assertViolation(request, "reason");
  }

  @Test
  @DisplayName("반려 사유가 공백으로만 구성되면 반려할 수 없다")
  void blankRejectReason() {

    ReportRejectRequest request = new ReportRejectRequest("   ", 0L);

    assertViolation(request, "reason");
  }

  @Test
  @DisplayName("반려 사유가 1자이면 유효성 검사를 통과한다")
  void minimumRejectReason() {

    ReportRejectRequest request = new ReportRejectRequest("오", 0L);

    assertTrue(validator.validate(request).isEmpty());
  }

  @Test
  @DisplayName("반려 사유가 정확히 1000자이면 검사를 통과한다")
  void maximumRejectReason() {

    // 최대 허용 길이의 경계값을 검사한다.
    String reason = "가".repeat(1000);

    ReportRejectRequest request = new ReportRejectRequest(reason, 0L);

    assertTrue(validator.validate(request).isEmpty());
  }

  @Test
  @DisplayName("반려 사유가 1000자를 초과하면 반려할 수 없다")
  void tooLongRejectReason() {

    String reason = "가".repeat(1001);

    ReportRejectRequest request = new ReportRejectRequest(reason, 0L);

    assertViolation(request, "reason");
  }

  @Test
  @DisplayName("보고서 버전이 누락되면 반려할 수 없다")
  void missingRejectVersion() {

    ReportRejectRequest request = new ReportRejectRequest("업무 내용을 다시 확인해 주세요.", null);

    assertViolation(request, "version");
  }

  @Test
  @DisplayName("보고서 버전이 음수이면 반려할 수 없다")
  void negativeRejectVersion() {

    ReportRejectRequest request = new ReportRejectRequest("업무 내용을 다시 확인해 주세요.", -1L);

    assertViolation(request, "version");
  }

  @Test
  @DisplayName("보고서 버전이 0이어도 반려 요청이 가능하다")
  void zeroRejectVersion() {

    ReportRejectRequest request = new ReportRejectRequest("사진을 다시 첨부해 주세요.", 0L);

    assertTrue(validator.validate(request).isEmpty());
  }

  /** 지정한 필드에서 유효성 검사 오류가 발생했는지 확인한다. */
  private void assertViolation(Object request, String fieldName) {

    assertTrue(
        validator.validate(request).stream()
            .anyMatch(violation -> violation.getPropertyPath().toString().equals(fieldName)),
        "Expected validation violation: " + fieldName);
  }
}
