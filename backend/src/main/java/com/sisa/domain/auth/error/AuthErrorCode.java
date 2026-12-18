package com.sisa.domain.auth.error;

import com.sisa.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum AuthErrorCode implements ErrorCode {
  EMAIL_ALREADY_EXISTS(
      HttpStatus.CONFLICT, "AUTH_EMAIL_ALREADY_EXISTS", "The email address is already registered."),

  EMAIL_VERIFICATION_FAILED(
      HttpStatus.BAD_REQUEST, "AUTH_EMAIL_VERIFICATION_FAILED", "Email verification failed."),

  VERIFICATION_CODE_INVALID(
      HttpStatus.BAD_REQUEST,
      "AUTH_VERIFICATION_CODE_INVALID",
      "The verification code is invalid."),

  VERIFICATION_CODE_EXPIRED(
      HttpStatus.BAD_REQUEST,
      "AUTH_VERIFICATION_CODE_EXPIRED",
      "The verification code has expired or does not exist."),

  VERIFICATION_ATTEMPTS_EXCEEDED(
      HttpStatus.TOO_MANY_REQUESTS,
      "AUTH_VERIFICATION_ATTEMPTS_EXCEEDED",
      "The maximum number of verification attempts has been exceeded."),

  VERIFICATION_RESEND_FAILED(
      HttpStatus.BAD_REQUEST,
      "AUTH_VERIFICATION_RESEND_FAILED",
      "Verification code resend failed."),

  VERIFICATION_RESEND_COOLDOWN(
      HttpStatus.TOO_MANY_REQUESTS,
      "AUTH_VERIFICATION_RESEND_COOLDOWN",
      "Please wait before requesting another verification code."),

  VERIFICATION_RESEND_LIMIT_EXCEEDED(
      HttpStatus.TOO_MANY_REQUESTS,
      "AUTH_VERIFICATION_RESEND_LIMIT_EXCEEDED",
      "The maximum number of verification code resend requests has been exceeded."),

  VERIFICATION_UNAVAILABLE(
      HttpStatus.SERVICE_UNAVAILABLE,
      "AUTH_VERIFICATION_UNAVAILABLE",
      "Email verification is temporarily unavailable."),

  RATE_LIMIT_EXCEEDED(
      HttpStatus.TOO_MANY_REQUESTS,
      "AUTH_RATE_LIMIT_EXCEEDED",
      "Too many requests. Please try again later."),

  RATE_LIMIT_UNAVAILABLE(
      HttpStatus.SERVICE_UNAVAILABLE,
      "AUTH_RATE_LIMIT_UNAVAILABLE",
      "Authentication is temporarily unavailable."),

  ACCESS_TOKEN_INVALID(
      HttpStatus.UNAUTHORIZED,
      "AUTH_ACCESS_TOKEN_INVALID",
      "The access token is invalid or expired."),

  ACCESS_TOKEN_VALIDATION_FAILED(
      HttpStatus.INTERNAL_SERVER_ERROR,
      "AUTH_ACCESS_TOKEN_VALIDATION_FAILED",
      "Access token validation failed."),

  REFRESH_TOKEN_INVALID(
      HttpStatus.UNAUTHORIZED,
      "AUTH_REFRESH_TOKEN_INVALID",
      "The refresh token is invalid or expired."),

  REFRESH_TOKEN_UNAVAILABLE(
      HttpStatus.SERVICE_UNAVAILABLE,
      "AUTH_REFRESH_TOKEN_UNAVAILABLE",
      "Refresh token management is temporarily unavailable."),

  REFRESH_TOKEN_OPERATION_FAILED(
      HttpStatus.INTERNAL_SERVER_ERROR,
      "AUTH_REFRESH_TOKEN_OPERATION_FAILED",
      "Refresh token operation failed."),

  TENANT_CONTEXT_CONFLICT(
      HttpStatus.CONFLICT, "AUTH_TENANT_CONTEXT_CONFLICT", "Authentication context has changed."),

  TENANT_CONTEXT_OPERATION_FAILED(
      HttpStatus.INTERNAL_SERVER_ERROR,
      "AUTH_TENANT_CONTEXT_OPERATION_FAILED",
      "Tenant context operation failed."),

  LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "AUTH_LOGIN_FAILED", "Invalid email or password."),

  LOGIN_OPERATION_FAILED(
      HttpStatus.INTERNAL_SERVER_ERROR, "AUTH_LOGIN_OPERATION_FAILED", "Login operation failed."),

  LOGOUT_OPERATION_FAILED(
      HttpStatus.INTERNAL_SERVER_ERROR, "AUTH_LOGOUT_OPERATION_FAILED", "Logout operation failed."),

  GOOGLE_AUTH_DISABLED(
      HttpStatus.SERVICE_UNAVAILABLE,
      "AUTH_GOOGLE_AUTH_DISABLED",
      "Google authentication is disabled."),

  GOOGLE_CHALLENGE_INVALID(
      HttpStatus.UNAUTHORIZED,
      "AUTH_GOOGLE_CHALLENGE_INVALID",
      "Google authentication challenge is invalid."),

  GOOGLE_ID_TOKEN_INVALID(
      HttpStatus.UNAUTHORIZED, "AUTH_GOOGLE_ID_TOKEN_INVALID", "Google ID token is invalid."),

  GOOGLE_LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "AUTH_GOOGLE_LOGIN_FAILED", "Google login failed."),

  GOOGLE_ACCOUNT_CONFLICT(
      HttpStatus.CONFLICT,
      "AUTH_GOOGLE_ACCOUNT_CONFLICT",
      "Google account registration conflicts with an existing account."),

  GOOGLE_AUTH_UNAVAILABLE(
      HttpStatus.SERVICE_UNAVAILABLE,
      "AUTH_GOOGLE_AUTH_UNAVAILABLE",
      "Google authentication is temporarily unavailable."),

  GOOGLE_AUTH_OPERATION_FAILED(
      HttpStatus.INTERNAL_SERVER_ERROR,
      "AUTH_GOOGLE_AUTH_OPERATION_FAILED",
      "Google authentication operation failed.");

  private final HttpStatus status;
  private final String code;
  private final String message;
}
