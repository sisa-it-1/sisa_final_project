package com.sisa.domain.auth.controller;

import com.sisa.domain.auth.dto.request.ResendVerificationRequest;
import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.request.VerifyEmailRequest;
import com.sisa.domain.auth.dto.response.ResendVerificationResponse;
import com.sisa.domain.auth.dto.response.SignupResponse;
import com.sisa.domain.auth.dto.response.VerifyEmailResponse;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.service.AuthRateLimitService;
import com.sisa.domain.auth.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

  private final AuthService authService;

  private final AuthRateLimitService authRateLimitService;

  @PostMapping("/signup")
  public ResponseEntity<SignupResponse> signup(@Valid @RequestBody SignupRequest request) {

    authRateLimitService.checkEmail(AuthRateLimitEndpoint.SIGNUP, request.email());

    SignupResponse response = authService.signup(request);

    return ResponseEntity.status(HttpStatus.CREATED).body(response);
  }

  @PostMapping("/verify-email")
  public ResponseEntity<VerifyEmailResponse> verifyEmail(
      @Valid @RequestBody VerifyEmailRequest request) {

    authRateLimitService.checkEmail(AuthRateLimitEndpoint.VERIFY_EMAIL, request.email());

    VerifyEmailResponse response = authService.verifyEmail(request);

    return ResponseEntity.ok(response);
  }

  @PostMapping("/resend-verification-code")
  public ResponseEntity<ResendVerificationResponse> resendVerificationCode(
      @Valid @RequestBody ResendVerificationRequest request) {

    authRateLimitService.checkEmail(
        AuthRateLimitEndpoint.RESEND_VERIFICATION_CODE, request.email());

    ResendVerificationResponse response = authService.resendVerificationCode(request);

    return ResponseEntity.ok(response);
  }
}
