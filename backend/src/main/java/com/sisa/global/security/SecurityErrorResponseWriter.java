package com.sisa.global.security;

import com.sisa.global.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class SecurityErrorResponseWriter {

  private final ObjectMapper objectMapper;

  public void write(HttpServletRequest request, HttpServletResponse response, ErrorCode errorCode)
      throws IOException {

    if (response.isCommitted()) {
      return;
    }

    response.setStatus(errorCode.getStatus().value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());

    if (errorCode.getStatus() == HttpStatus.UNAUTHORIZED) {
      response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
    }

    var body =
        Map.of(
            "type", "about:blank",
            "title", errorCode.getStatus().getReasonPhrase(),
            "status", errorCode.getStatus().value(),
            "detail", errorCode.getMessage(),
            "instance", request.getRequestURI(),
            "code", errorCode.getCode());

    objectMapper.writeValue(response.getOutputStream(), body);
  }
}
