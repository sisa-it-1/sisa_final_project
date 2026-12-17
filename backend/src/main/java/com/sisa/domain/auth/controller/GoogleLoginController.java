package com.sisa.domain.auth.controller;

import com.sisa.domain.auth.config.GoogleAuthProperties;
import com.sisa.domain.auth.dto.request.GoogleLoginRequest;
import com.sisa.domain.auth.dto.response.GoogleChallengeResponse;
import com.sisa.domain.auth.dto.response.LoginResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.google.GoogleChallenge;
import com.sisa.domain.auth.google.GoogleChallengeCookie;
import com.sisa.domain.auth.service.GoogleChallengeService;
import com.sisa.domain.auth.service.GoogleLoginService;
import com.sisa.domain.auth.service.LoginResult;
import com.sisa.global.error.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/google")
@RequiredArgsConstructor
public class GoogleLoginController {

  private final GoogleAuthProperties googleAuthProperties;

  private final GoogleChallengeService googleChallengeService;

  private final GoogleChallengeCookie googleChallengeCookie;

  private final GoogleLoginService googleLoginService;

  @PostMapping("/challenge")
  public ResponseEntity<GoogleChallengeResponse> challenge() {

    GoogleChallenge challenge = googleChallengeService.issue();

    GoogleChallengeResponse response =
        new GoogleChallengeResponse(challenge.nonce(), challenge.expiresIn());

    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.SET_COOKIE, challenge.cookie().toString())
        .body(response);
  }

  @PostMapping("/login")
  public ResponseEntity<LoginResponse> login(
      @Valid @RequestBody GoogleLoginRequest request, HttpServletRequest servletRequest) {

    // 無効時はChallenge Cookieの有無に関係なく拒否する。
    if (!Boolean.TRUE.equals(googleAuthProperties.enabled())) {

      throw new BusinessException(AuthErrorCode.GOOGLE_AUTH_DISABLED);
    }

    String challengeId = googleChallengeCookie.resolve(servletRequest);

    // セッション発行後に削除Cookieの生成が
    // 失敗しないよう事前に生成する。
    ResponseCookie deletionCookie = googleChallengeCookie.createDeletionCookie();

    LoginResult result = googleLoginService.login(request, challengeId);

    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header(
            HttpHeaders.SET_COOKIE,
            result.refreshTokenCookie().toString(),
            deletionCookie.toString())
        .body(result.response());
  }
}
