package com.sisa.domain.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.config.AuthRateLimitProperties.EndpointPolicy;
import com.sisa.domain.auth.config.AuthRateLimitProperties.IpOnlyEndpointPolicy;
import com.sisa.domain.auth.config.AuthRateLimitProperties.LimitPolicy;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("認証API Rate Limiting設定のバリデーションテスト")
class AuthRateLimitPropertiesTest {

  private static final String SECRET = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=";

  private static final LimitPolicy IP_POLICY = new LimitPolicy(10, Duration.ofMinutes(1));

  private static final LimitPolicy EMAIL_POLICY = new LimitPolicy(5, Duration.ofMinutes(10));

  private static final EndpointPolicy ENDPOINT_POLICY = new EndpointPolicy(IP_POLICY, EMAIL_POLICY);

  private static final EndpointPolicy LOGIN_POLICY =
      new EndpointPolicy(
          new LimitPolicy(30, Duration.ofMinutes(1)), new LimitPolicy(5, Duration.ofMinutes(5)));

  private static final IpOnlyEndpointPolicy GOOGLE_CHALLENGE_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(30, Duration.ofMinutes(1)));

  private static final IpOnlyEndpointPolicy GOOGLE_LOGIN_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(30, Duration.ofMinutes(1)));

  private static final IpOnlyEndpointPolicy REFRESH_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(60, Duration.ofMinutes(1)));

  private static final IpOnlyEndpointPolicy TENANT_CONTEXT_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(30, Duration.ofMinutes(1)));

  private static final IpOnlyEndpointPolicy LOGOUT_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(60, Duration.ofMinutes(1)));

  private static ValidatorFactory validatorFactory;

  private static Validator validator;

  @BeforeAll
  static void setUp() {

    validatorFactory = Validation.buildDefaultValidatorFactory();

    validator = validatorFactory.getValidator();
  }

  @AfterAll
  static void tearDown() {

    validatorFactory.close();
  }

  @Test
  @DisplayName("正常なRate Limiting設定は許可される")
  void acceptsValidProperties() {

    AuthRateLimitProperties properties = createProperties();

    assertThat(validator.validate(properties)).isEmpty();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "invalid-secret!", "YWJj"})
  @DisplayName("不正なHMAC秘密鍵を拒否する")
  void rejectsInvalidHmacSecret(String secret) {

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            secret,
            List.of(),
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            LOGIN_POLICY,
            GOOGLE_CHALLENGE_POLICY,
            GOOGLE_LOGIN_POLICY,
            REFRESH_POLICY,
            LOGOUT_POLICY,
            TENANT_CONTEXT_POLICY);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("hmacSecretValid");
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1})
  @DisplayName("不正な最大リクエスト回数を拒否する")
  void rejectsInvalidMaxRequests(int maxRequests) {

    LimitPolicy policy = new LimitPolicy(maxRequests, Duration.ofMinutes(1));

    assertThat(validator.validate(policy))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("maxRequests");
  }

  @ParameterizedTest
  @MethodSource("invalidWindows")
  @DisplayName("不正な制限期間を拒否する")
  void rejectsInvalidWindow(Duration window) {

    LimitPolicy policy = new LimitPolicy(10, window);

    assertThat(validator.validate(policy))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("windowValid");
  }

  @Test
  @DisplayName("制限期間が存在しない場合は拒否する")
  void rejectsNullWindow() {

    LimitPolicy policy = new LimitPolicy(10, null);

    assertThat(validator.validate(policy))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("window");
  }

  @Test
  @DisplayName("1ミリ秒の制限期間は許可される")
  void acceptsMinimumWindow() {

    LimitPolicy policy = new LimitPolicy(1, Duration.ofMillis(1));

    assertThat(validator.validate(policy)).isEmpty();
  }

  @Test
  @DisplayName("最大許容範囲の制限期間は許可される")
  void acceptsMaximumWindow() {

    LimitPolicy policy = new LimitPolicy(10, Duration.ofMillis(9_007_199_254_740_991L));

    assertThat(validator.validate(policy)).isEmpty();
  }

  @Test
  @DisplayName("必須のAPI設定が存在しない場合は拒否する")
  void rejectsMissingEndpointPolicies() {

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            SECRET, List.of(), null, null, null, null, null, null, null, null, null);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains(
            "signup",
            "verifyEmail",
            "resendVerificationCode",
            "login",
            "googleChallenge",
            "googleLogin",
            "refresh",
            "logout",
            "tenantContext");
  }

  @Test
  @DisplayName("IPまたはEmail制限設定が存在しない場合は拒否する")
  void rejectsMissingLimitPolicies() {

    EndpointPolicy policy = new EndpointPolicy(null, null);

    assertThat(validator.validate(policy))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("ip", "email");
  }

  @Test
  @DisplayName("ネストされた制限設定も検証される")
  void validatesNestedPolicies() {

    EndpointPolicy invalidPolicy =
        new EndpointPolicy(new LimitPolicy(0, Duration.ofMinutes(1)), EMAIL_POLICY);

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            SECRET,
            List.of(),
            invalidPolicy,
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            LOGIN_POLICY,
            GOOGLE_CHALLENGE_POLICY,
            GOOGLE_LOGIN_POLICY,
            REFRESH_POLICY,
            LOGOUT_POLICY,
            TENANT_CONTEXT_POLICY);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("signup.ip.maxRequests");
  }

  @Test
  @DisplayName("信頼するProxyが未設定の場合は空の一覧を使用する")
  void usesEmptyTrustedProxiesByDefault() {

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            SECRET,
            null,
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            LOGIN_POLICY,
            GOOGLE_CHALLENGE_POLICY,
            GOOGLE_LOGIN_POLICY,
            REFRESH_POLICY,
            LOGOUT_POLICY,
            TENANT_CONTEXT_POLICY);

    assertThat(properties.trustedProxies()).isEmpty();

    assertThat(validator.validate(properties)).isEmpty();
  }

  @Test
  @DisplayName("空白のProxy設定を拒否する")
  void rejectsBlankTrustedProxy() {

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            SECRET,
            List.of(" "),
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            LOGIN_POLICY,
            GOOGLE_CHALLENGE_POLICY,
            GOOGLE_LOGIN_POLICY,
            REFRESH_POLICY,
            LOGOUT_POLICY,
            TENANT_CONTEXT_POLICY);

    assertThat(validator.validate(properties)).isNotEmpty();
  }

  @Test
  @DisplayName("Proxy一覧は外部から変更されない")
  void defensivelyCopiesTrustedProxies() {

    List<String> proxies = new ArrayList<>(List.of("192.0.2.10"));

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            SECRET,
            proxies,
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            LOGIN_POLICY,
            GOOGLE_CHALLENGE_POLICY,
            GOOGLE_LOGIN_POLICY,
            REFRESH_POLICY,
            LOGOUT_POLICY,
            TENANT_CONTEXT_POLICY);

    proxies.add("192.0.2.11");

    assertThat(properties.trustedProxies()).containsExactly("192.0.2.10");
  }

  @Test
  @DisplayName("HMAC秘密鍵を文字列表現に出力しない")
  void hidesHmacSecretInToString() {

    AuthRateLimitProperties properties = createProperties();

    assertThat(properties.toString()).contains("hmacSecret=REDACTED").doesNotContain(SECRET);
  }

  @Test
  @DisplayName("31バイトのHMAC秘密鍵を拒否する")
  void rejectsSecretBelowMinimumLength() {

    String secret = Base64.getEncoder().encodeToString(new byte[31]);

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            secret,
            List.of(),
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            LOGIN_POLICY,
            GOOGLE_CHALLENGE_POLICY,
            GOOGLE_LOGIN_POLICY,
            REFRESH_POLICY,
            LOGOUT_POLICY,
            TENANT_CONTEXT_POLICY);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("hmacSecretValid");
  }

  @ParameterizedTest
  @ValueSource(ints = {32, 33, 64})
  @DisplayName("32バイト以上のHMAC秘密鍵は許可される")
  void acceptsValidHmacSecretLength(int length) {

    String secret = Base64.getEncoder().encodeToString(new byte[length]);

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            secret,
            List.of(),
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            LOGIN_POLICY,
            GOOGLE_CHALLENGE_POLICY,
            GOOGLE_LOGIN_POLICY,
            REFRESH_POLICY,
            LOGOUT_POLICY,
            TENANT_CONTEXT_POLICY);

    assertThat(validator.validate(properties)).isEmpty();
  }

  @Test
  @DisplayName("信頼するProxy一覧を直接変更できない")
  void preventsModificationOfTrustedProxies() {

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            SECRET,
            List.of("192.0.2.10"),
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            LOGIN_POLICY,
            GOOGLE_CHALLENGE_POLICY,
            GOOGLE_LOGIN_POLICY,
            REFRESH_POLICY,
            LOGOUT_POLICY,
            TENANT_CONTEXT_POLICY);

    assertThatThrownBy(() -> properties.trustedProxies().add("192.0.2.11"))
        .isInstanceOf(UnsupportedOperationException.class);

    assertThat(properties.trustedProxies()).containsExactly("192.0.2.10");
  }

  @Test
  @DisplayName("最大整数値のリクエスト回数設定を許可する")
  void acceptsMaximumRequestCount() {

    LimitPolicy policy = new LimitPolicy(Integer.MAX_VALUE, Duration.ofMinutes(1));

    assertThat(validator.validate(policy)).isEmpty();
  }

  @Test
  @DisplayName("ログインAPIの不正な制限設定を拒否する")
  void rejectsInvalidLoginPolicy() {

    EndpointPolicy invalidLoginPolicy =
        new EndpointPolicy(
            new LimitPolicy(0, Duration.ofMinutes(1)), new LimitPolicy(5, Duration.ZERO));

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            SECRET,
            List.of(),
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            invalidLoginPolicy,
            GOOGLE_CHALLENGE_POLICY,
            GOOGLE_LOGIN_POLICY,
            REFRESH_POLICY,
            LOGOUT_POLICY,
            TENANT_CONTEXT_POLICY);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("login.ip.maxRequests", "login.email.windowValid");
  }

  @Test
  @DisplayName("正常なRefresh IP制限設定を許可する")
  void acceptsRefreshIpPolicy() {

    assertThat(validator.validate(REFRESH_POLICY)).isEmpty();

    assertThat(REFRESH_POLICY.ip().maxRequests()).isEqualTo(60);

    assertThat(REFRESH_POLICY.ip().window()).isEqualTo(Duration.ofMinutes(1));
  }

  @Test
  @DisplayName("Refresh IP制限設定が存在しない場合は拒否する")
  void rejectsMissingRefreshIpPolicy() {

    IpOnlyEndpointPolicy policy = new IpOnlyEndpointPolicy(null);

    assertThat(validator.validate(policy))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("ip");
  }

  @Test
  @DisplayName("Refresh IP制限の不正な回数と期間を拒否する")
  void rejectsInvalidRefreshIpPolicy() {

    IpOnlyEndpointPolicy policy = new IpOnlyEndpointPolicy(new LimitPolicy(0, Duration.ZERO));

    assertThat(validator.validate(policy))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("ip.maxRequests", "ip.windowValid");
  }

  @Test
  @DisplayName("正常なLogout IP制限設定を許可する")
  void acceptsLogoutIpPolicy() {

    AuthRateLimitProperties properties = createProperties();

    assertThat(validator.validate(properties)).isEmpty();

    assertThat(properties.logout().ip().maxRequests()).isEqualTo(60);

    assertThat(properties.logout().ip().window()).isEqualTo(Duration.ofMinutes(1));

    assertThat(properties.toString())
        .contains("logout=")
        .contains("hmacSecret=REDACTED")
        .doesNotContain(SECRET);
  }

  @Test
  @DisplayName("Logout IP制限の不正な回数と期間を拒否する")
  void rejectsInvalidLogoutIpPolicy() {

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            SECRET,
            List.of(),
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            ENDPOINT_POLICY,
            LOGIN_POLICY,
            GOOGLE_CHALLENGE_POLICY,
            GOOGLE_LOGIN_POLICY,
            REFRESH_POLICY,
            new IpOnlyEndpointPolicy(new LimitPolicy(0, Duration.ZERO)),
            TENANT_CONTEXT_POLICY);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("logout.ip.maxRequests", "logout.ip.windowValid");
  }

  @Test
  @DisplayName("正常なGoogle認証IP制限設定を許可する")
  void acceptsGoogleIpPolicies() {
    AuthRateLimitProperties properties = createProperties();

    assertThat(validator.validate(properties)).isEmpty();
    assertThat(properties.googleChallenge().ip().maxRequests()).isEqualTo(30);
    assertThat(properties.googleChallenge().ip().window()).isEqualTo(Duration.ofMinutes(1));
    assertThat(properties.googleLogin().ip().maxRequests()).isEqualTo(30);
    assertThat(properties.googleLogin().ip().window()).isEqualTo(Duration.ofMinutes(1));
    assertThat(properties.toString())
        .contains("googleChallenge=", "googleLogin=", "hmacSecret=REDACTED")
        .doesNotContain(SECRET);
  }

  @ParameterizedTest
  @ValueSource(strings = {"googleChallenge", "googleLogin"})
  @DisplayName("Google認証の必須IP制限設定の欠落を拒否する")
  void rejectsMissingGoogleIpPolicy(String field) {
    AuthRateLimitProperties properties = googlePolicies(field, new IpOnlyEndpointPolicy(null));

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .containsExactly(field + ".ip");
  }

  @ParameterizedTest
  @ValueSource(strings = {"googleChallenge", "googleLogin"})
  @DisplayName("Google認証IP制限の不正な回数と期間を拒否する")
  void rejectsInvalidGoogleIpPolicy(String field) {
    AuthRateLimitProperties properties =
        googlePolicies(field, new IpOnlyEndpointPolicy(new LimitPolicy(0, Duration.ZERO)));

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .containsExactlyInAnyOrder(field + ".ip.maxRequests", field + ".ip.windowValid");
  }

  private static AuthRateLimitProperties googlePolicies(String field, IpOnlyEndpointPolicy policy) {
    return new AuthRateLimitProperties(
        SECRET,
        List.of(),
        ENDPOINT_POLICY,
        ENDPOINT_POLICY,
        ENDPOINT_POLICY,
        LOGIN_POLICY,
        "googleChallenge".equals(field) ? policy : GOOGLE_CHALLENGE_POLICY,
        "googleLogin".equals(field) ? policy : GOOGLE_LOGIN_POLICY,
        REFRESH_POLICY,
        LOGOUT_POLICY,
        TENANT_CONTEXT_POLICY);
  }

  private static AuthRateLimitProperties createProperties() {

    return new AuthRateLimitProperties(
        SECRET,
        List.of(),
        ENDPOINT_POLICY,
        ENDPOINT_POLICY,
        ENDPOINT_POLICY,
        LOGIN_POLICY,
        GOOGLE_CHALLENGE_POLICY,
        GOOGLE_LOGIN_POLICY,
        REFRESH_POLICY,
        LOGOUT_POLICY,
        TENANT_CONTEXT_POLICY);
  }

  private static Stream<Duration> invalidWindows() {

    return Stream.of(
        Duration.ZERO,
        Duration.ofSeconds(-1),
        Duration.ofNanos(1),
        Duration.ofNanos(1_500_000),
        Duration.ofMillis(9_007_199_254_740_992L));
  }

  private static AuthRateLimitProperties tenantProperties(IpOnlyEndpointPolicy policy) {
    return new AuthRateLimitProperties(
        SECRET,
        List.of(),
        ENDPOINT_POLICY,
        ENDPOINT_POLICY,
        ENDPOINT_POLICY,
        LOGIN_POLICY,
        GOOGLE_CHALLENGE_POLICY,
        GOOGLE_LOGIN_POLICY,
        REFRESH_POLICY,
        LOGOUT_POLICY,
        policy);
  }

  @Test
  @DisplayName("会社コンテキストIP制限の正常設定を許可する")
  void acceptsTenantContextPolicy() {
    var properties = tenantProperties(TENANT_CONTEXT_POLICY);
    assertThat(validator.validate(properties)).isEmpty();
    assertThat(properties.tenantContext().ip().maxRequests()).isEqualTo(30);
    assertThat(properties.tenantContext().ip().window()).isEqualTo(Duration.ofMinutes(1));
    assertThat(properties.toString())
        .contains("tenantContext=", "hmacSecret=REDACTED")
        .doesNotContain(SECRET);
  }

  @Test
  @DisplayName("会社コンテキスト制限設定の欠落を拒否する")
  void rejectsMissingTenantContextPolicy() {
    assertThat(validator.validate(tenantProperties(null)))
        .extracting(v -> v.getPropertyPath().toString())
        .containsExactly("tenantContext");
  }

  @Test
  @DisplayName("会社コンテキストIP設定の欠落を拒否する")
  void rejectsMissingTenantContextIpPolicy() {
    assertThat(validator.validate(tenantProperties(new IpOnlyEndpointPolicy(null))))
        .extracting(v -> v.getPropertyPath().toString())
        .containsExactly("tenantContext.ip");
  }

  @Test
  @DisplayName("会社コンテキストIP制限の不正な回数と期間を拒否する")
  void rejectsInvalidTenantContextIpPolicy() {
    assertThat(
            validator.validate(
                tenantProperties(new IpOnlyEndpointPolicy(new LimitPolicy(0, Duration.ZERO)))))
        .extracting(v -> v.getPropertyPath().toString())
        .containsExactlyInAnyOrder("tenantContext.ip.maxRequests", "tenantContext.ip.windowValid");
  }
}
