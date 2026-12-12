package com.sisa.global.error;

import com.sisa.domain.auth.error.AuthRateLimitExceededException;
import com.sisa.global.security.SecurityErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

  @ExceptionHandler(AuthRateLimitExceededException.class)
  public ResponseEntity<ProblemDetail> handleAuthRateLimitExceededException(
      AuthRateLimitExceededException exception) {

    ProblemDetail problem = createProblemDetail(exception.getErrorCode());

    return ResponseEntity.status(exception.getErrorCode().getStatus())
        .header(HttpHeaders.RETRY_AFTER, Long.toString(exception.getRetryAfterSeconds()))
        .body(problem);
  }

  @ExceptionHandler(BusinessException.class)
  public ProblemDetail handleBusinessException(BusinessException exception) {
    return createProblemDetail(exception.getErrorCode());
  }

  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception exception,
      Object body,
      HttpHeaders headers,
      HttpStatusCode statusCode,
      WebRequest request) {

    ProblemDetail problem;

    if (exception instanceof MethodArgumentNotValidException validationException) {
      problem = createProblemDetail(CommonErrorCode.VALIDATION_FAILED);

      var errors =
          validationException.getBindingResult().getFieldErrors().stream()
              .map(error -> new FieldValidationError(error.getField(), "Invalid value."))
              .toList();

      problem.setProperty("errors", errors);

    } else if (exception instanceof HttpMessageNotReadableException) {
      problem = createProblemDetail(CommonErrorCode.MALFORMED_JSON);

    } else {
      problem = createHttpProblem(statusCode);

      if (statusCode.is5xxServerError()) {
        log.error("Unexpected MVC exception", exception);
      }
    }

    return super.handleExceptionInternal(exception, problem, headers, statusCode, request);
  }

  @ExceptionHandler(Exception.class)
  public ProblemDetail handleUnexpectedException(Exception exception) {
    log.error("Unexpected server error", exception);

    return createProblemDetail(CommonErrorCode.INTERNAL_SERVER_ERROR);
  }

  private ProblemDetail createProblemDetail(ErrorCode errorCode) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(errorCode.getStatus(), errorCode.getMessage());

    problem.setProperty("code", errorCode.getCode());

    return problem;
  }

  private ProblemDetail createHttpProblem(HttpStatusCode statusCode) {
    return switch (statusCode.value()) {
      case 400 -> createProblemDetail(CommonErrorCode.INVALID_REQUEST);
      case 404 -> createProblemDetail(CommonErrorCode.RESOURCE_NOT_FOUND);
      case 405 -> createProblemDetail(CommonErrorCode.METHOD_NOT_ALLOWED);
      case 500 -> createProblemDetail(CommonErrorCode.INTERNAL_SERVER_ERROR);
      default -> {
        ProblemDetail problem =
            ProblemDetail.forStatusAndDetail(
                statusCode,
                statusCode.is5xxServerError()
                    ? "An unexpected server error occurred."
                    : "Request could not be processed.");

        problem.setProperty("code", "COMMON_HTTP_" + statusCode.value());

        yield problem;
      }
    };
  }

  public record FieldValidationError(String field, String message) {}

  @ExceptionHandler(AuthenticationException.class)
  public ResponseEntity<ProblemDetail> handleAuthenticationException(
      AuthenticationException exception) {

    return ResponseEntity.status(SecurityErrorCode.UNAUTHORIZED.getStatus())
        .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        .body(createProblemDetail(SecurityErrorCode.UNAUTHORIZED));
  }

  @ExceptionHandler(AccessDeniedException.class)
  public ResponseEntity<ProblemDetail> handleAccessDeniedException(
      AccessDeniedException exception) {

    var authentication = SecurityContextHolder.getContext().getAuthentication();

    if (authentication == null
        || !authentication.isAuthenticated()
        || authentication instanceof AnonymousAuthenticationToken) {

      return ResponseEntity.status(SecurityErrorCode.UNAUTHORIZED.getStatus())
          .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
          .body(createProblemDetail(SecurityErrorCode.UNAUTHORIZED));
    }

    return ResponseEntity.status(SecurityErrorCode.ACCESS_DENIED.getStatus())
        .body(createProblemDetail(SecurityErrorCode.ACCESS_DENIED));
  }
}
