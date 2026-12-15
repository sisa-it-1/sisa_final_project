package com.sisa.domain.auth.controller;

import com.sisa.domain.auth.dto.request.LoginRequest;
import com.sisa.domain.auth.dto.request.ResendVerificationRequest;
import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.request.VerifyEmailRequest;
import com.sisa.domain.auth.dto.response.LoginResponse;
import com.sisa.domain.auth.dto.response.MeResponse;
import com.sisa.domain.auth.dto.response.RefreshResponse;
import com.sisa.domain.auth.dto.response.ResendVerificationResponse;
import com.sisa.domain.auth.dto.response.SignupResponse;
import com.sisa.domain.auth.dto.response.VerifyEmailResponse;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.service.AuthRateLimitService;
import com.sisa.domain.auth.service.AuthService;
import com.sisa.domain.auth.service.LoginResult;
import com.sisa.domain.auth.service.LoginService;
import com.sisa.domain.auth.service.RefreshResult;
import com.sisa.domain.auth.service.RefreshService;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.global.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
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

  private final LoginService loginService;

  private final RefreshService refreshService;

  private final RefreshTokenCookieResolver refreshTokenCookieResolver;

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

  @PostMapping("/login")
  public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {

    authRateLimitService.checkEmail(AuthRateLimitEndpoint.LOGIN, request.email());

    LoginResult result = loginService.login(request);

    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.SET_COOKIE, result.refreshTokenCookie().toString())
        .body(result.response());
  }

  @PostMapping("/refresh")
  public ResponseEntity<RefreshResponse> refresh(HttpServletRequest request) {

    String tokenValue = refreshTokenCookieResolver.resolve(request);

    RefreshResult result = refreshService.refresh(tokenValue);

    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.SET_COOKIE, result.refreshTokenCookie().toString())
        .body(result.response());
  }

  @GetMapping("/me")
  public ResponseEntity<MeResponse> me(@AuthenticationPrincipal AuthenticatedUser principal) {

    MeResponse response =
        new MeResponse(
            principal.userId(), principal.email(), principal.displayName(), principal.status());

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }
}
