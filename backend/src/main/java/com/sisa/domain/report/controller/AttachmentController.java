package com.sisa.domain.report.controller;

import com.sisa.domain.report.dto.response.AttachmentResponse;
import com.sisa.domain.report.service.AttachmentContentService;
import com.sisa.domain.report.service.AttachmentContentService.AttachmentContent;
import com.sisa.domain.report.service.AttachmentDeleteService;
import com.sisa.domain.report.service.AttachmentService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 업무 보고서의 사진 첨부 및 관리 API를 제공하는 Controller. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.report.attachment", name = "enabled", havingValue = "true")
public class AttachmentController {

  private final AttachmentService attachmentService;
  private final AttachmentContentService attachmentContentService;
  private final AttachmentDeleteService attachmentDeleteService;

  /**
   * 업무 수행에 필요한 사진을 업로드한다.
   *
   * <p>RPT-API-01: 사진 업로드.
   */
  @PostMapping(
      value = "/assignments/{assignmentId}/attachments",
      consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  public AttachmentResponse upload(
      @PathVariable("assignmentId") Long assignmentId, @RequestPart("file") MultipartFile file) {

    // 사진의 형식, 용량 및 업로드 권한은 Service에서 검사한다.
    // 업로드된 사진은 최초 STAGED 상태로 저장된다.
    return attachmentService.upload(assignmentId, file);
  }

  /**
   * 첨부파일의 실제 이미지 데이터를 조회한다.
   *
   * <p>RPT-API-02: 사진 조회.
   */
  @GetMapping("/attachments/{attachmentId}/content")
  public ResponseEntity<byte[]> getContent(@PathVariable("attachmentId") Long attachmentId) {

    // 조회 권한을 검사한 후 실제 이미지 데이터를 가져온다.
    AttachmentContent content = attachmentContentService.getContent(attachmentId);

    // 사진이 공용 캐시 또는 브라우저 캐시에 저장되지 않도록 한다.
    // 내부 저장 경로와 저장 키는 응답에 포함하지 않는다.
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(content.contentType()))
        .contentLength(content.sizeBytes())
        .cacheControl(CacheControl.noStore().cachePrivate())
        .header("X-Content-Type-Options", "nosniff")
        .body(content.content());
  }

  /**
   * 아직 보고서에 연결되지 않은 임시 사진을 삭제한다.
   *
   * <p>RPT-API-03: 사진 삭제.
   */
  @DeleteMapping("/attachments/{attachmentId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable("attachmentId") Long attachmentId) {

    // 사진의 소유권 및 상태는 Service에서 검사한다.
    // 이미 보고서에 연결된 ATTACHED 사진은 삭제할 수 없다.
    attachmentDeleteService.delete(attachmentId);
  }
}
