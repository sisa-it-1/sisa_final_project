package com.sisa.domain.task.service;

import com.sisa.domain.task.dto.AssignmentDetailResponse;
import com.sisa.domain.task.dto.AssignmentTranslationResponse;
import com.sisa.domain.task.dto.TaskResponse;
import com.sisa.domain.task.dto.TaskTranslationResponse;
import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.ratelimit.TranslationRateLimiter;
import com.sisa.domain.translation.service.TranslationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 업무 지시의 제목과 본문을 공통 번역 서비스로 번역한다 (TRN-API-04, TRN-API-05).
 *
 * <p>순서는 「상세 조회 권한 확인 → 번역 언어 확인 → 호출 횟수 확인 → 번역」이다. 권한이 없거나 지원하지 않는 언어이면 횟수를 세지 않는다. 제목과 본문을 함께
 * 번역해도 1회로 센다 (게시판·업무 보고 번역과 합산).
 *
 * <p>원문과 업무 버전은 기존 상세 조회(짧은 읽기 트랜잭션)로 가져온다. 이 클래스는 트랜잭션을 열지 않으므로 외부 번역 API를 기다리는 동안 DB 트랜잭션을 잡지
 * 않는다. 번역문은 저장하지 않고 업무와 배정도 변경하지 않는다.
 */
@Service
@RequiredArgsConstructor
public class TaskTranslationService {

  private final TaskService taskService;
  private final AssignmentService assignmentService;
  private final TranslationService translationService;
  private final TranslationRateLimiter rateLimiter;

  /** 본사 관리자의 업무 상세와 같은 권한으로 업무 지시를 번역한다 (TRN-API-04). */
  public TaskTranslationResponse translateTask(
      TaskActor actor, Long taskId, String targetLanguage) {

    // 업무 상세 조회와 같은 조건(HQ_ADMIN, 현재 회사)으로 원문을 가져온다.
    TaskResponse task = taskService.getDetail(actor, taskId);

    Translated translated = translate(actor.userId(), task.title(), task.content(), targetLanguage);

    return new TaskTranslationResponse(
        task.id(),
        task.version(),
        translated.targetLanguage(),
        translated.title(),
        translated.content());
  }

  /** 배정 업무 상세와 같은 권한으로 업무 지시를 번역한다 (TRN-API-05). */
  public AssignmentTranslationResponse translateAssignment(
      AssignmentActor actor, Long assignmentId, String targetLanguage) {

    // 배정 상세 조회와 같은 조건(현재 회사, 지점 역할, 담당자, VIEW_TASK)으로 원문을 가져온다.
    AssignmentDetailResponse assignment = assignmentService.getDetail(actor, assignmentId);

    Translated translated =
        translate(actor.userId(), assignment.title(), assignment.content(), targetLanguage);

    // 원문 버전은 배정 버전이 아니라 업무 버전이다.
    return new AssignmentTranslationResponse(
        assignment.id(),
        assignment.taskId(),
        assignment.taskVersion(),
        translated.targetLanguage(),
        translated.title(),
        translated.content());
  }

  private Translated translate(Long userId, String title, String content, String targetLanguage) {

    // 지원하지 않는 언어이면 횟수를 세기 전에 거부한다.
    Language language = Language.from(targetLanguage);

    rateLimiter.acquire(userId);

    String translatedTitle = translationService.translate(title, targetLanguage).translatedText();

    // 본문은 선택 입력이므로 내용이 있을 때만 번역한다. 실패하면 제목만 번역된 결과도 반환하지 않는다.
    String translatedContent =
        hasText(content)
            ? translationService.translate(content, targetLanguage).translatedText()
            : null;

    return new Translated(language.getCode(), translatedTitle, translatedContent);
  }

  private static boolean hasText(String text) {
    return text != null && !text.isBlank();
  }

  private record Translated(String targetLanguage, String title, String content) {}
}
