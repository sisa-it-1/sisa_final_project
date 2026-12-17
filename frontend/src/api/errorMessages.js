const codeKeys = {
  COMMON_INVALID_REQUEST: "errors.common.invalidRequest",
  COMMON_VALIDATION_FAILED: "errors.common.validationFailed",
  COMMON_MALFORMED_JSON: "errors.common.malformedJson",
  COMMON_RESOURCE_NOT_FOUND: "errors.common.resourceNotFound",
  COMMON_METHOD_NOT_ALLOWED: "errors.common.methodNotAllowed",
  COMMON_INTERNAL_SERVER_ERROR: "errors.common.internalServerError",
  SECURITY_UNAUTHORIZED: "errors.security.unauthorized",
  SECURITY_ACCESS_DENIED: "errors.security.accessDenied",
  AUTH_EMAIL_ALREADY_EXISTS: "errors.auth.emailAlreadyExists",
  AUTH_EMAIL_VERIFICATION_FAILED: "errors.auth.emailVerificationFailed",
  AUTH_VERIFICATION_CODE_INVALID: "errors.auth.verificationCodeInvalid",
  AUTH_VERIFICATION_CODE_EXPIRED: "errors.auth.verificationCodeExpired",
  AUTH_VERIFICATION_ATTEMPTS_EXCEEDED: "errors.auth.verificationAttemptsExceeded",
  AUTH_VERIFICATION_RESEND_FAILED: "errors.auth.verificationResendFailed",
  AUTH_VERIFICATION_RESEND_COOLDOWN: "errors.auth.verificationResendCooldown",
  AUTH_VERIFICATION_RESEND_LIMIT_EXCEEDED: "errors.auth.verificationResendLimitExceeded",
  AUTH_VERIFICATION_UNAVAILABLE: "errors.auth.verificationUnavailable",
  AUTH_RATE_LIMIT_EXCEEDED: "errors.auth.rateLimitExceeded",
  AUTH_RATE_LIMIT_UNAVAILABLE: "errors.auth.rateLimitUnavailable",
  AUTH_ACCESS_TOKEN_INVALID: "errors.auth.accessTokenInvalid",
  AUTH_ACCESS_TOKEN_VALIDATION_FAILED: "errors.auth.accessTokenValidationFailed",
  AUTH_REFRESH_TOKEN_INVALID: "errors.auth.refreshTokenInvalid",
  AUTH_REFRESH_TOKEN_UNAVAILABLE: "errors.auth.refreshTokenUnavailable",
  AUTH_REFRESH_TOKEN_OPERATION_FAILED: "errors.auth.refreshTokenOperationFailed",
  AUTH_LOGIN_FAILED: "errors.auth.loginFailed",
  AUTH_LOGIN_OPERATION_FAILED: "errors.auth.loginOperationFailed",
  AUTH_LOGOUT_OPERATION_FAILED: "errors.auth.logoutOperationFailed",
  MAIL_SEND_FAILED: "errors.mail.sendFailed",
}

const statusKeys = {
  400: codeKeys.COMMON_INVALID_REQUEST,
  401: codeKeys.SECURITY_UNAUTHORIZED,
  403: codeKeys.SECURITY_ACCESS_DENIED,
  404: codeKeys.COMMON_RESOURCE_NOT_FOUND,
  405: codeKeys.COMMON_METHOD_NOT_ALLOWED,
  409: "errors.common.conflict",
  429: "errors.common.tooManyRequests",
  500: codeKeys.COMMON_INTERNAL_SERVER_ERROR,
  503: "errors.common.serviceUnavailable",
}

export function getApiErrorKey(error) {
  if (Object.hasOwn(codeKeys, error?.code)) return codeKeys[error.code]
  if (Object.hasOwn(statusKeys, error?.status)) return statusKeys[error.status]
  if (error?.status >= 500 && error.status < 600) return "errors.common.serverError"
  if (error?.status >= 400 && error.status < 500) return "errors.common.requestFailed"
  if (error?.kind === "network") return "errors.network"
  if (error?.kind === "timeout") return "errors.timeout"
  if (error?.kind === "cancelled") return "errors.cancelled"
  return "errors.unknown"
}
