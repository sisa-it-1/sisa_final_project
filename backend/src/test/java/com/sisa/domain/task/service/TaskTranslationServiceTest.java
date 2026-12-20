package com.sisa.domain.task.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.task.dto.AssignmentDetailResponse;
import com.sisa.domain.task.dto.AssignmentTranslationResponse;
import com.sisa.domain.task.dto.TaskResponse;
import com.sisa.domain.task.dto.TaskTranslationResponse;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.entity.TaskStatus;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.client.FakeTranslationClient;
import com.sisa.domain.translation.client.TranslationClient;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.domain.translation.ratelimit.TranslationRateLimiter;
import com.sisa.domain.translation.service.TranslationService;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 업무 지시 번역 Service 테스트 (TRN-API-04, TRN-API-05). 실제 Azure 대신 FakeTranslationClient를 사용한다. */
class TaskTranslationServiceTest {

  private static final Long USER_ID = 201L;
  private static final Long TENANT_ID = 101L;
  private static final Long TASK_ID = 300L;
  private static final Long ASSIGNMENT_ID = 301L;
  private static final String TITLE = "店舗清掃";
  private static final String CONTENT = "開店前に店舗を清掃してください。";

  private final TaskActor hqActor = new TaskActor(USER_ID, TENANT_ID, TaskRole.HQ_ADMIN);
  private final AssignmentActor staffActor =
      new AssignmentActor(
          USER_ID, TENANT_ID, 11L, TaskRole.STAFF, Set.of(), Set.of(5L), Set.of(5L));

  private TaskService taskService;
  private AssignmentService assignmentService;
  private TranslationRateLimiter rateLimiter;
  private FakeTranslationClient fakeClient;
  private TaskTranslationService service;

  @BeforeEach
  void setUp() {
    taskService = mock(TaskService.class);
    assignmentService = mock(AssignmentService.class);
    rateLimiter = mock(TranslationRateLimiter.class);
    fakeClient = new FakeTranslationClient();
    service = create(new TranslationService(fakeClient));
  }

  private TaskTranslationService create(TranslationService translationService) {
    return new TaskTranslationService(
        taskService, assignmentService, translationService, rateLimiter);
  }

  @Test
  @DisplayName("본사 관리자의 업무 제목과 본문을 번역하고 횟수는 1회로 센다")
  void translatesTaskTitleAndContent() {
    when(taskService.getDetail(hqActor, TASK_ID)).thenReturn(task(CONTENT, 2L));

    TaskTranslationResponse response = service.translateTask(hqActor, TASK_ID, "ko");

    assertThat(response)
        .isEqualTo(
            new TaskTranslationResponse(TASK_ID, 2L, "ko", "[ko] " + TITLE, "[ko] " + CONTENT));
    assertThat(fakeClient.getCallCount()).isEqualTo(2);
    verify(rateLimiter, times(1)).acquire(USER_ID);
  }

  @Test
  @DisplayName("배정 번역의 sourceVersion은 배정 버전이 아니라 업무 버전이다")
  void assignmentTranslationUsesTaskVersion() {
    // 배정 버전 9, 업무 버전 4
    when(assignmentService.getDetail(staffActor, ASSIGNMENT_ID))
        .thenReturn(assignment(CONTENT, 9L, 4L));

    AssignmentTranslationResponse response =
        service.translateAssignment(staffActor, ASSIGNMENT_ID, "ja");

    assertThat(response)
        .isEqualTo(
            new AssignmentTranslationResponse(
                ASSIGNMENT_ID, TASK_ID, 4L, "ja", "[ja] " + TITLE, "[ja] " + CONTENT));
    verify(rateLimiter, times(1)).acquire(USER_ID);
  }

  @ParameterizedTest
  @ValueSource(strings = {"ko", "ja", "en", "EN"})
  @DisplayName("한국어·일본어·영어로 번역하고 언어 코드는 소문자로 반환한다")
  void supportsThreeLanguages(String code) {
    when(taskService.getDetail(hqActor, TASK_ID)).thenReturn(task(CONTENT, 0L));

    TaskTranslationResponse response = service.translateTask(hqActor, TASK_ID, code);

    String expected = code.toLowerCase();
    assertThat(response.targetLanguage()).isEqualTo(expected);
    assertThat(response.translatedTitle()).isEqualTo("[" + expected + "] " + TITLE);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "  \n\t"})
  @DisplayName("본문이 없거나 공백뿐이면 제목만 번역하고 translatedContent는 null이다")
  void translatesOnlyTitleWithoutContent(String content) {
    when(taskService.getDetail(hqActor, TASK_ID)).thenReturn(task(content, 1L));
    when(assignmentService.getDetail(staffActor, ASSIGNMENT_ID))
        .thenReturn(assignment(content, 0L, 1L));

    assertThat(service.translateTask(hqActor, TASK_ID, "ko").translatedContent()).isNull();
    assertThat(service.translateAssignment(staffActor, ASSIGNMENT_ID, "ko").translatedContent())
        .isNull();

    // 두 요청 모두 제목 번역 1회씩만 호출한다.
    assertThat(fakeClient.getCallCount()).isEqualTo(2);
  }

  @Test
  @DisplayName("업무 상세 조회 권한이 없으면 호출 횟수와 번역 API를 사용하지 않는다")
  void doesNotTranslateTaskWithoutPermission() {
    when(taskService.getDetail(hqActor, TASK_ID))
        .thenThrow(new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED));

    assertError(
        () -> service.translateTask(hqActor, TASK_ID, "ko"), TaskErrorCode.TASK_ACCESS_DENIED);

    verifyNoInteractions(rateLimiter);
    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  @DisplayName("배정 상세 조회 권한이 없거나 배정이 없으면 호출 횟수와 번역 API를 사용하지 않는다")
  void doesNotTranslateAssignmentWithoutPermission() {
    when(assignmentService.getDetail(staffActor, ASSIGNMENT_ID))
        .thenThrow(new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED))
        .thenThrow(new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    assertError(
        () -> service.translateAssignment(staffActor, ASSIGNMENT_ID, "ko"),
        TaskErrorCode.TASK_ACCESS_DENIED);
    assertError(
        () -> service.translateAssignment(staffActor, ASSIGNMENT_ID, "ko"),
        TaskErrorCode.TASK_NOT_FOUND);

    verifyNoInteractions(rateLimiter);
    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  @DisplayName("지원하지 않는 언어이면 호출 횟수를 세지 않는다")
  void rejectsUnsupportedLanguageBeforeRateLimit() {
    when(taskService.getDetail(hqActor, TASK_ID)).thenReturn(task(CONTENT, 0L));

    assertError(
        () -> service.translateTask(hqActor, TASK_ID, "zh"),
        TranslationErrorCode.LANGUAGE_UNSUPPORTED);

    verifyNoInteractions(rateLimiter);
    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  @DisplayName("호출 횟수를 넘거나 확인할 수 없으면(Redis 장애) 번역 API를 호출하지 않는다")
  void doesNotTranslateWhenRateLimitRejects() {
    when(assignmentService.getDetail(staffActor, ASSIGNMENT_ID))
        .thenReturn(assignment(CONTENT, 0L, 0L));
    doThrow(new BusinessException(TranslationErrorCode.RATE_LIMITED))
        .doThrow(new BusinessException(TranslationErrorCode.RATE_LIMIT_UNAVAILABLE))
        .when(rateLimiter)
        .acquire(any());

    assertError(
        () -> service.translateAssignment(staffActor, ASSIGNMENT_ID, "ko"),
        TranslationErrorCode.RATE_LIMITED);
    assertError(
        () -> service.translateAssignment(staffActor, ASSIGNMENT_ID, "ko"),
        TranslationErrorCode.RATE_LIMIT_UNAVAILABLE);

    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  @DisplayName("제목 번역이 실패하면 본문은 번역하지 않고 오류를 그대로 전달한다")
  void propagatesTitleFailure() {
    when(taskService.getDetail(hqActor, TASK_ID)).thenReturn(task(CONTENT, 0L));
    fakeClient.willFail();

    assertError(
        () -> service.translateTask(hqActor, TASK_ID, "ko"),
        TranslationErrorCode.PROVIDER_UNAVAILABLE);

    assertThat(fakeClient.getCallCount()).isEqualTo(1);
  }

  @Test
  @DisplayName("제목 번역 후 본문 번역이 실패하면 일부 결과를 반환하지 않는다")
  void failsWholeRequestWhenContentTranslationFails() {
    AtomicInteger calls = new AtomicInteger();
    TranslationClient secondCallFails =
        (String text, Language language) -> {
          if (calls.incrementAndGet() == 2) {
            throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);
          }
          return new TranslationResult("[" + language.getCode() + "] " + text, language);
        };
    TaskTranslationService failing = create(new TranslationService(secondCallFails));
    when(assignmentService.getDetail(staffActor, ASSIGNMENT_ID))
        .thenReturn(assignment(CONTENT, 0L, 0L));

    assertError(
        () -> failing.translateAssignment(staffActor, ASSIGNMENT_ID, "ko"),
        TranslationErrorCode.PROVIDER_UNAVAILABLE);

    assertThat(calls.get()).isEqualTo(2);
    verify(rateLimiter, times(1)).acquire(USER_ID);
  }

  private static void assertError(Runnable call, ErrorCode errorCode) {
    assertThatThrownBy(call::run)
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(errorCode);
  }

  private static TaskResponse task(String content, Long version) {
    return new TaskResponse(
        TASK_ID, TITLE, content, LocalDateTime.now().plusDays(1), TaskStatus.PUBLISHED, version);
  }

  private static AssignmentDetailResponse assignment(
      String content, Long assignmentVersion, Long taskVersion) {
    return new AssignmentDetailResponse(
        ASSIGNMENT_ID,
        TASK_ID,
        5L,
        11L,
        TITLE,
        content,
        LocalDateTime.now().plusDays(1),
        TaskAssignmentStatus.ASSIGNED,
        false,
        true,
        assignmentVersion,
        taskVersion);
  }
}
