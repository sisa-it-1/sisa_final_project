package com.sisa.global.security;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class CsrfController {

  @GetMapping("/csrf")
  public ResponseEntity<CsrfResponse> csrf(CsrfToken csrfToken) {

    CsrfResponse response =
        new CsrfResponse(
            csrfToken.getHeaderName(), csrfToken.getParameterName(), csrfToken.getToken());

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }

  public record CsrfResponse(String headerName, String parameterName, String token) {}
}
