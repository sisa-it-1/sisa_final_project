package com.sisa.domain.translation.controller;

import com.sisa.domain.translation.dto.request.TranslationRequest;
import com.sisa.domain.translation.dto.response.TranslationResponse;
import com.sisa.domain.translation.service.TranslationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/translations")
@RequiredArgsConstructor
public class TranslationController {
  private final TranslationService translationService;

  @PostMapping
  public ResponseEntity<TranslationResponse> translate(
      @Valid @RequestBody TranslationRequest request) {

    String translatedText =
        translationService.translate(request.text(), request.targetLanguage()); // 시키기
    return ResponseEntity.ok(new TranslationResponse(translatedText)); // 돌려주기
  }
}
