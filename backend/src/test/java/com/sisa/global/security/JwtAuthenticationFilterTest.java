package com.sisa.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.service.AuthenticatedUserService;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import com.sisa.global.error.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.CannotCreateTransactionException;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("JWT認証Filter単体テスト")
class JwtAuthenticationFilterTest {

  private static final String PROTECTED_URL = "/api/auth/me";

  private static final String TOKEN = "exampleHeader.examplePayload.exampleSignature";

  private static final Long USER_ID = 1L;

  private static final String EMAIL = "user@example.com";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String INTERNAL_ERROR_MARKER = "sensitive-internal-error";

  private static final Instant ISSUED_AT = Instant.parse("2026-12-13T10:00:00Z");

  private static final VerifiedAccessToken VERIFIED_TOKEN =
      new VerifiedAccessToken(
          USER_ID,
          "test-token-id",
          ISSUED_AT,
          ISSUED_AT.plusSeconds(900),
          new AccessTokenContext(
              TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

  private static final AuthenticatedUser PRINCIPAL =
      new AuthenticatedUser(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

  @Mock private JwtTokenProvider jwtTokenProvider;

  @Mock private AuthenticatedUserService authenticatedUserService;

  @Mock private FilterChain filterChain;

  private JwtAuthenticationFilter filter;

  private MockHttpServletResponse response;

  @BeforeEach
  void setUp() {

    SecurityContextHolder.clearContext();

    filter =
        new JwtAuthenticationFilter(
            new BearerTokenResolver(),
            jwtTokenProvider,
            authenticatedUserService,
            new SecurityErrorResponseWriter(new ObjectMapper()));

    response = new MockHttpServletResponse();
  }

  @AfterEach
  void tearDown() {

    SecurityContextHolder.clearContext();
  }

  @Test
  @DisplayName("Authorization Headerがない場合はFilter Chainを継続する")
  void continuesWithoutAuthorizationHeader() throws Exception {

    MockHttpServletRequest request = createRequest();

    filter.doFilter(request, response, filterChain);

    verify(filterChain).doFilter(request, response);

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);

    assertNoAuthentication();
  }

  @Test
  @DisplayName("Tokenがない場合は既存の認証情報を変更しない")
  void preservesExistingAuthenticationWithoutToken() throws Exception {

    Authentication existing = setExistingAuthentication();

    MockHttpServletRequest request = createRequest();

    doAnswer(
            invocation -> {
              assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(existing);

              return null;
            })
        .when(filterChain)
        .doFilter(request, response);

    filter.doFilter(request, response, filterChain);

    assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(existing);

    verify(filterChain).doFilter(request, response);

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("正常Tokenから認証情報を生成してSecurityContextに登録する")
  void authenticatesValidAccessToken() throws Exception {

    Authentication existing = setExistingAuthentication();

    mockSuccessfulAuthentication();

    MockHttpServletRequest request = createAuthorizedRequest();

    doAnswer(
            invocation -> {
              Authentication authentication =
                  SecurityContextHolder.getContext().getAuthentication();

              assertThat(authentication)
                  .isNotNull()
                  .isNotSameAs(existing)
                  .isInstanceOf(UsernamePasswordAuthenticationToken.class);

              assertThat(authentication.isAuthenticated()).isTrue();

              assertThat(authentication.getPrincipal()).isEqualTo(PRINCIPAL).isNotSameAs(PRINCIPAL);

              AuthenticatedUser principal = (AuthenticatedUser) authentication.getPrincipal();

              assertThat(principal.scope()).isEqualTo(AuthScope.ACCOUNT);

              assertThat(principal.tenantId()).isNull();

              principal.requireAccountScope();

              assertThat(authentication.getDetails())
                  .isEqualTo(
                      new AuthenticatedSession(
                          USER_ID, VERIFIED_TOKEN.context().sessionId(), TenantContext.account()));

              assertThat(authentication.toString())
                  .doesNotContain(VERIFIED_TOKEN.context().sessionId().toString());

              assertThat(authentication.getName()).isEqualTo(USER_ID.toString());

              assertThat(authentication.getCredentials()).isNull();

              assertThat(authentication.getAuthorities()).isEmpty();

              assertThat(authentication.toString()).doesNotContain(TOKEN, EMAIL, DISPLAY_NAME);

              assertThat(request.getSession(false)).isNull();

              return null;
            })
        .when(filterChain)
        .doFilter(request, response);

    filter.doFilter(request, response, filterChain);

    InOrder order = inOrder(jwtTokenProvider, authenticatedUserService, filterChain);

    order.verify(jwtTokenProvider).verifyAccessToken(TOKEN);

    order.verify(authenticatedUserService).load(USER_ID);

    order.verify(filterChain).doFilter(request, response);

    verifyNoMoreInteractions(jwtTokenProvider, authenticatedUserService, filterChain);

    assertThat(response.getStatus()).isEqualTo(200);

    assertThat(request.getSession(false)).isNull();

    assertNoAuthentication();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Bearer",
        "Basic credentials",
        "Bearer invalid-token",
        "Bearer aaa.bbb.ccc, Bearer ddd.eee.fff"
      })
  @DisplayName("不正なAuthorization Headerの場合は401を返す")
  void rejectsMalformedAuthorizationHeader(String header) throws Exception {

    MockHttpServletRequest request = createRequest();

    request.addHeader(HttpHeaders.AUTHORIZATION, header);

    filter.doFilter(request, response, filterChain);

    assertFailure(AuthErrorCode.ACCESS_TOKEN_INVALID);

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("複数Authorization Headerの場合は認証を拒否する")
  void rejectsMultipleAuthorizationHeaders() throws Exception {

    MockHttpServletRequest request = createAuthorizedRequest();

    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer another.header.signature");

    filter.doFilter(request, response, filterChain);

    assertFailure(AuthErrorCode.ACCESS_TOKEN_INVALID);

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("JWT検証失敗時は401を返し既存の認証情報もクリアする")
  void rejectsInvalidAccessToken() throws Exception {

    setExistingAuthentication();

    when(jwtTokenProvider.verifyAccessToken(TOKEN))
        .thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID));

    filter.doFilter(createAuthorizedRequest(), response, filterChain);

    assertFailure(AuthErrorCode.ACCESS_TOKEN_INVALID);

    verify(jwtTokenProvider).verifyAccessToken(TOKEN);

    verifyNoInteractions(authenticatedUserService);
  }

  @Test
  @DisplayName("JWT検証基盤の内部障害時は500を返す")
  void handlesJwtValidationFailure() throws Exception {

    when(jwtTokenProvider.verifyAccessToken(TOKEN))
        .thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_VALIDATION_FAILED));

    filter.doFilter(createAuthorizedRequest(), response, filterChain);

    assertFailure(AuthErrorCode.ACCESS_TOKEN_VALIDATION_FAILED);

    verify(jwtTokenProvider).verifyAccessToken(TOKEN);

    verifyNoInteractions(authenticatedUserService);
  }

  @Test
  @DisplayName("会員状態確認に失敗した場合は401を返す")
  void rejectsInvalidUser() throws Exception {

    when(jwtTokenProvider.verifyAccessToken(TOKEN)).thenReturn(VERIFIED_TOKEN);

    when(authenticatedUserService.load(USER_ID))
        .thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID));

    filter.doFilter(createAuthorizedRequest(), response, filterChain);

    assertFailure(AuthErrorCode.ACCESS_TOKEN_INVALID);

    verify(authenticatedUserService).load(USER_ID);
  }

  @Test
  @DisplayName("会員情報取得時の内部障害は500として処理する")
  void handlesUserLookupFailure() throws Exception {

    when(jwtTokenProvider.verifyAccessToken(TOKEN)).thenReturn(VERIFIED_TOKEN);

    when(authenticatedUserService.load(USER_ID))
        .thenThrow(new BusinessException(CommonErrorCode.INTERNAL_SERVER_ERROR));

    filter.doFilter(createAuthorizedRequest(), response, filterChain);

    assertFailure(CommonErrorCode.INTERNAL_SERVER_ERROR);

    verify(authenticatedUserService).load(USER_ID);
  }

  @Test
  @DisplayName("トランザクション開始失敗時もFail Closedとする")
  void handlesTransactionFailure() throws Exception {

    when(jwtTokenProvider.verifyAccessToken(TOKEN)).thenReturn(VERIFIED_TOKEN);

    when(authenticatedUserService.load(USER_ID))
        .thenThrow(new CannotCreateTransactionException(INTERNAL_ERROR_MARKER + " " + EMAIL));

    filter.doFilter(createAuthorizedRequest(), response, filterChain);

    assertFailure(CommonErrorCode.INTERNAL_SERVER_ERROR);
  }

  @Test
  @DisplayName("認証Principalがnullの場合は認証を許可しない")
  void rejectsNullPrincipal() throws Exception {

    when(jwtTokenProvider.verifyAccessToken(TOKEN)).thenReturn(VERIFIED_TOKEN);

    when(authenticatedUserService.load(USER_ID)).thenReturn(null);

    filter.doFilter(createAuthorizedRequest(), response, filterChain);

    assertFailure(CommonErrorCode.INTERNAL_SERVER_ERROR);
  }

  @Test
  @DisplayName("後続処理の例外をJWT認証エラーへ変換しない")
  void propagatesDownstreamBusinessException() throws Exception {

    mockSuccessfulAuthentication();

    MockHttpServletRequest request = createAuthorizedRequest();

    BusinessException downstreamException =
        new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);

    doThrow(downstreamException).when(filterChain).doFilter(request, response);

    assertThatThrownBy(() -> filter.doFilter(request, response, filterChain))
        .isSameAs(downstreamException);

    verify(filterChain).doFilter(request, response);

    assertThat(response.getContentAsString()).isEmpty();

    assertNoAuthentication();
  }

  @Test
  @DisplayName("Tokenなしの後続処理例外を認証エラーへ変換しない")
  void propagatesDownstreamExceptionWithoutToken() throws Exception {

    MockHttpServletRequest request = createRequest();

    ServletException downstreamException = new ServletException("Downstream processing failed.");

    doThrow(downstreamException).when(filterChain).doFilter(request, response);

    assertThatThrownBy(() -> filter.doFilter(request, response, filterChain))
        .isSameAs(downstreamException);

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);

    assertThat(response.getContentAsString()).isEmpty();

    assertNoAuthentication();
  }

  @Test
  @DisplayName("同一Threadの後続リクエストに認証情報が残らない")
  void isolatesAuthenticationBetweenRequests() throws Exception {

    mockSuccessfulAuthentication();

    MockHttpServletRequest firstRequest = createAuthorizedRequest();

    MockHttpServletRequest secondRequest = createRequest();

    MockHttpServletResponse secondResponse = new MockHttpServletResponse();

    doAnswer(
            invocation -> {
              assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
                  .isEqualTo(PRINCIPAL)
                  .isNotSameAs(PRINCIPAL);

              return null;
            })
        .when(filterChain)
        .doFilter(firstRequest, response);

    doAnswer(
            invocation -> {
              assertNoAuthentication();

              return null;
            })
        .when(filterChain)
        .doFilter(secondRequest, secondResponse);

    filter.doFilter(firstRequest, response, filterChain);

    assertNoAuthentication();

    filter.doFilter(secondRequest, secondResponse, filterChain);

    assertNoAuthentication();

    verify(jwtTokenProvider).verifyAccessToken(TOKEN);

    verify(authenticatedUserService).load(USER_ID);

    verify(filterChain).doFilter(firstRequest, response);

    verify(filterChain).doFilter(secondRequest, secondResponse);

    verifyNoMoreInteractions(jwtTokenProvider, authenticatedUserService, filterChain);
  }

  @ParameterizedTest
  @ValueSource(longs = {1L, Long.MAX_VALUE})
  @DisplayName("検証済みJWTのTENANT認証コンテキストをPrincipalに伝播する")
  void propagatesVerifiedTenantContext(long tenantId) throws Exception {

    VerifiedAccessToken tenantToken = createTenantAccessToken(tenantId);

    when(jwtTokenProvider.verifyAccessToken(TOKEN)).thenReturn(tenantToken);

    when(authenticatedUserService.load(USER_ID)).thenReturn(PRINCIPAL);

    MockHttpServletRequest request = createAuthorizedRequest();

    // クライアント指定値は認証済み会社IDとして使用しない。
    request.addHeader("X-Tenant-Id", "999");
    request.addParameter("tenantId", "999");
    request.addHeader("X-Session-Id", "00000000-0000-0000-0000-000000000000");
    request.addParameter("sid", "00000000-0000-0000-0000-000000000000");

    doAnswer(
            invocation -> {
              Authentication authentication =
                  SecurityContextHolder.getContext().getAuthentication();

              assertThat(authentication)
                  .isNotNull()
                  .isInstanceOf(UsernamePasswordAuthenticationToken.class);

              assertThat(authentication.isAuthenticated()).isTrue();

              AuthenticatedUser principal = (AuthenticatedUser) authentication.getPrincipal();

              assertThat(principal).isNotSameAs(PRINCIPAL);

              assertThat(principal.userId()).isEqualTo(USER_ID);

              assertThat(principal.email()).isEqualTo(EMAIL);

              assertThat(principal.displayName()).isEqualTo(DISPLAY_NAME);

              assertThat(principal.status()).isEqualTo(UserStatus.ACTIVE);

              assertThat(principal.scope()).isEqualTo(AuthScope.TENANT);

              assertThat(principal.tenantId()).isEqualTo(tenantId);

              assertThat(principal.requireTenantId()).isEqualTo(tenantId);

              assertThat(principal.tenantContext()).isEqualTo(TenantContext.tenant(tenantId));

              assertThat(authentication.getDetails())
                  .isEqualTo(
                      new AuthenticatedSession(
                          USER_ID,
                          tenantToken.context().sessionId(),
                          TenantContext.tenant(tenantId)));

              assertThat(authentication.toString())
                  .doesNotContain(tenantToken.context().sessionId().toString());

              assertThatThrownBy(principal::requireAccountScope)
                  .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);

              assertThat(authentication.getName()).isEqualTo(USER_ID.toString());

              assertThat(authentication.getCredentials()).isNull();

              assertThat(authentication.getAuthorities()).isEmpty();

              assertThat(authentication.toString()).doesNotContain(TOKEN, EMAIL, DISPLAY_NAME);

              assertThat(request.getSession(false)).isNull();

              return null;
            })
        .when(filterChain)
        .doFilter(request, response);

    filter.doFilter(request, response, filterChain);

    InOrder order = inOrder(jwtTokenProvider, authenticatedUserService, filterChain);

    order.verify(jwtTokenProvider).verifyAccessToken(TOKEN);

    order.verify(authenticatedUserService).load(USER_ID);

    order.verify(filterChain).doFilter(request, response);

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(jwtTokenProvider, authenticatedUserService, filterChain);

    assertThat(response.getStatus()).isEqualTo(200);

    // DB取得時のPrincipalを変更しない。
    assertThat(PRINCIPAL.scope()).isEqualTo(AuthScope.ACCOUNT);

    assertThat(PRINCIPAL.tenantId()).isNull();

    assertNoAuthentication();
  }

  @Test
  @DisplayName("DB側の認証コンテキストより検証済みJWTを優先する")
  void usesVerifiedContextInsteadOfLoadedContext() throws Exception {

    AuthenticatedUser loadedUser =
        new AuthenticatedUser(
            USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE, TenantContext.tenant(999L));

    when(jwtTokenProvider.verifyAccessToken(TOKEN)).thenReturn(VERIFIED_TOKEN);

    when(authenticatedUserService.load(USER_ID)).thenReturn(loadedUser);

    MockHttpServletRequest request = createAuthorizedRequest();

    doAnswer(
            invocation -> {
              AuthenticatedUser principal =
                  (AuthenticatedUser)
                      SecurityContextHolder.getContext().getAuthentication().getPrincipal();

              assertThat(principal).isEqualTo(PRINCIPAL).isNotSameAs(loadedUser);

              assertThat(principal.scope()).isEqualTo(AuthScope.ACCOUNT);

              assertThat(principal.tenantId()).isNull();

              assertThatThrownBy(principal::requireTenantId)
                  .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);

              return null;
            })
        .when(filterChain)
        .doFilter(request, response);

    filter.doFilter(request, response, filterChain);

    verify(jwtTokenProvider).verifyAccessToken(TOKEN);

    verify(authenticatedUserService).load(USER_ID);

    verify(filterChain).doFilter(request, response);

    verifyNoMoreInteractions(jwtTokenProvider, authenticatedUserService, filterChain);

    assertThat(loadedUser.tenantId()).isEqualTo(999L);

    assertNoAuthentication();
  }

  @Test
  @DisplayName("JWTとDBの会員IDが一致しない場合はFail Closedとする")
  void rejectsMismatchedAuthenticatedUser() throws Exception {

    setExistingAuthentication();

    AuthenticatedUser differentUser =
        new AuthenticatedUser(USER_ID + 1, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

    when(jwtTokenProvider.verifyAccessToken(TOKEN)).thenReturn(createTenantAccessToken(101L));

    when(authenticatedUserService.load(USER_ID)).thenReturn(differentUser);

    filter.doFilter(createAuthorizedRequest(), response, filterChain);

    assertFailure(CommonErrorCode.INTERNAL_SERVER_ERROR);

    verify(jwtTokenProvider).verifyAccessToken(TOKEN);

    verify(authenticatedUserService).load(USER_ID);

    verifyNoMoreInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("TENANT JWTでも無効な会員は認証しない")
  void rejectsTenantTokenForInvalidUser() throws Exception {

    setExistingAuthentication();

    when(jwtTokenProvider.verifyAccessToken(TOKEN)).thenReturn(createTenantAccessToken(101L));

    when(authenticatedUserService.load(USER_ID))
        .thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID));

    filter.doFilter(createAuthorizedRequest(), response, filterChain);

    assertFailure(AuthErrorCode.ACCESS_TOKEN_INVALID);

    verify(jwtTokenProvider).verifyAccessToken(TOKEN);

    verify(authenticatedUserService).load(USER_ID);

    verifyNoMoreInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("TENANT認証後の後続処理例外でもSecurityContextをクリアする")
  void clearsTenantContextAfterDownstreamFailure() throws Exception {

    when(jwtTokenProvider.verifyAccessToken(TOKEN)).thenReturn(createTenantAccessToken(101L));

    when(authenticatedUserService.load(USER_ID)).thenReturn(PRINCIPAL);

    MockHttpServletRequest request = createAuthorizedRequest();

    ServletException downstream = new ServletException("Downstream processing failed.");

    doAnswer(
            invocation -> {
              AuthenticatedUser principal =
                  (AuthenticatedUser)
                      SecurityContextHolder.getContext().getAuthentication().getPrincipal();

              assertThat(principal.requireTenantId()).isEqualTo(101L);

              throw downstream;
            })
        .when(filterChain)
        .doFilter(request, response);

    assertThatThrownBy(() -> filter.doFilter(request, response, filterChain)).isSameAs(downstream);

    verify(jwtTokenProvider).verifyAccessToken(TOKEN);

    verify(authenticatedUserService).load(USER_ID);

    verify(filterChain).doFilter(request, response);

    verifyNoMoreInteractions(jwtTokenProvider, authenticatedUserService, filterChain);

    assertThat(response.getContentAsString()).isEmpty();

    assertNoAuthentication();
  }

  private static VerifiedAccessToken createTenantAccessToken(long tenantId) {

    return new VerifiedAccessToken(
        USER_ID,
        VERIFIED_TOKEN.tokenId(),
        ISSUED_AT,
        ISSUED_AT.plusSeconds(900),
        new AccessTokenContext(
            TenantContext.tenant(tenantId), VERIFIED_TOKEN.context().sessionId()));
  }

  private void mockSuccessfulAuthentication() {

    when(jwtTokenProvider.verifyAccessToken(TOKEN)).thenReturn(VERIFIED_TOKEN);

    when(authenticatedUserService.load(USER_ID)).thenReturn(PRINCIPAL);
  }

  private static MockHttpServletRequest createRequest() {

    return new MockHttpServletRequest("GET", PROTECTED_URL);
  }

  private static MockHttpServletRequest createAuthorizedRequest() {

    MockHttpServletRequest request = createRequest();

    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN);

    return request;
  }

  private static Authentication setExistingAuthentication() {

    Authentication authentication =
        UsernamePasswordAuthenticationToken.authenticated("existing-principal", null, List.of());

    SecurityContext context = SecurityContextHolder.createEmptyContext();

    context.setAuthentication(authentication);

    SecurityContextHolder.setContext(context);

    return authentication;
  }

  private static void assertNoAuthentication() {

    assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
  }

  private void assertFailure(ErrorCode expectedErrorCode) throws Exception {

    assertThat(response.getStatus()).isEqualTo(expectedErrorCode.getStatus().value());

    assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);

    String body = response.getContentAsString();

    assertThat(JsonPath.<String>read(body, "$.code")).isEqualTo(expectedErrorCode.getCode());

    assertThat(JsonPath.<Integer>read(body, "$.status"))
        .isEqualTo(expectedErrorCode.getStatus().value());

    assertThat(JsonPath.<String>read(body, "$.detail")).isEqualTo(expectedErrorCode.getMessage());

    assertThat(JsonPath.<String>read(body, "$.instance")).isEqualTo(PROTECTED_URL);

    assertThat(body).doesNotContain(TOKEN, EMAIL, DISPLAY_NAME, INTERNAL_ERROR_MARKER);

    if (expectedErrorCode.getStatus().value() == 401) {

      assertThat(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");

    } else {

      assertThat(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isNull();
    }

    assertNoAuthentication();

    verifyNoInteractions(filterChain);
  }
}
