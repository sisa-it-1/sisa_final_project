package com.sisa.domain.auth.controller;

import com.sisa.domain.auth.dto.request.TenantContextRequest;
import com.sisa.domain.auth.dto.response.RefreshResponse;
import com.sisa.domain.auth.service.AuthenticatedSessionResolver;
import com.sisa.domain.auth.service.RefreshResult;
import com.sisa.domain.auth.service.TenantContextService;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

@RestController
@RequestMapping("/api/auth/tenant-context")
public class TenantContextController {

  private final AuthenticatedSessionResolver sessionResolver;
  private final RefreshTokenCookieResolver cookieResolver;
  private final TenantContextService service;
  private final ObjectReader requestReader;

  public TenantContextController(
      AuthenticatedSessionResolver sessionResolver,
      RefreshTokenCookieResolver cookieResolver,
      TenantContextService service,
      ObjectMapper objectMapper) {
    this.sessionResolver = sessionResolver;
    this.cookieResolver = cookieResolver;
    this.service = service;
    // このAPIだけで重複キーおよび後続JSONを拒否する。
    this.requestReader =
        objectMapper
            .readerFor(JsonNode.class)
            .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  }

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<RefreshResponse> select(
      Authentication authentication,
      HttpServletRequest request,
      @RequestBody(required = false) byte[] body) {
    AuthenticatedSession session = sessionResolver.resolve(authentication);
    String tokenValue = cookieResolver.resolve(request);
    TenantContext target = parseTarget(body);
    return respond(service.changeTenantContext(tokenValue, session, target));
  }

  @DeleteMapping
  public ResponseEntity<RefreshResponse> clear(
      Authentication authentication,
      HttpServletRequest request,
      @RequestBody(required = false) byte[] body) {
    AuthenticatedSession session = sessionResolver.resolve(authentication);
    String tokenValue = cookieResolver.resolve(request);
    if (body != null && body.length != 0) {
      throw new BusinessException(CommonErrorCode.INVALID_REQUEST);
    }
    return respond(service.changeTenantContext(tokenValue, session, TenantContext.account()));
  }

  private TenantContext parseTarget(byte[] body) {
    if (body == null || body.length == 0) {
      throw new BusinessException(CommonErrorCode.MALFORMED_JSON);
    }
    JsonNode root;
    try {
      root = requestReader.readValue(body);
    } catch (JacksonException exception) {
      throw new BusinessException(CommonErrorCode.MALFORMED_JSON);
    }
    if (!root.isObject() || root.size() != 1 || !root.has("tenantId")) {
      throw new BusinessException(CommonErrorCode.INVALID_REQUEST);
    }
    Long tenantId = new TenantContextRequest(root.get("tenantId")).requireTenantId();
    return TenantContext.tenant(tenantId);
  }

  private static ResponseEntity<RefreshResponse> respond(RefreshResult result) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.SET_COOKIE, result.refreshTokenCookie().toString())
        .body(result.response());
  }
}
