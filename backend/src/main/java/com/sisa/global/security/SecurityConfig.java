package com.sisa.global.security;

import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.service.AuthenticatedUserService;
import jakarta.servlet.DispatcherType;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

  private final CustomAuthenticationEntryPoint authenticationEntryPoint;

  private final CustomAccessDeniedHandler accessDeniedHandler;

  @Bean
  public SecurityFilterChain securityFilterChain(
      HttpSecurity http,
      AuthRateLimitFilter authRateLimitFilter,
      JwtAuthenticationFilter jwtAuthenticationFilter)
      throws Exception {

    var paths = PathPatternRequestMatcher.withDefaults();

    http.csrf(csrf -> csrf.csrfTokenRepository(new CookieCsrfTokenRepository()))
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .exceptionHandling(
            exception ->
                exception
                    .authenticationEntryPoint(authenticationEntryPoint)
                    .accessDeniedHandler(accessDeniedHandler))
        .addFilterBefore(authRateLimitFilter, CsrfFilter.class)
        .addFilterAfter(jwtAuthenticationFilter, CsrfFilter.class)
        .authorizeHttpRequests(
            authorize ->
                authorize
                    .dispatcherTypeMatchers(DispatcherType.ERROR)
                    .permitAll()
                    .requestMatchers(PublicApiEndpoints.MATCHER)
                    .permitAll()

                    // 会員単位で利用できる認証済みAPI。
                    .requestMatchers(
                        paths.matcher(HttpMethod.GET, "/api/auth/me"),
                        paths.matcher(HttpMethod.GET, "/api/tenants/me"),
                        paths.matcher(HttpMethod.POST, "/api/invitations/accept"),
                        paths.matcher(HttpMethod.POST, "/api/auth/tenant-context"),
                        paths.matcher(HttpMethod.DELETE, "/api/auth/tenant-context"))
                    .access(requireScopes(AuthScope.ACCOUNT, AuthScope.TENANT))

                    // 初回会社作成はACCOUNT Scopeに限定する。
                    .requestMatchers(paths.matcher(HttpMethod.POST, "/api/tenants"))
                    .access(requireScopes(AuthScope.ACCOUNT))

                    // 明示的な例外以外の業務APIはTENANT Scopeを必須とする。
                    .requestMatchers(paths.matcher("/api/**"))
                    .access(requireScopes(AuthScope.TENANT))

                    // API以外の既存認証ポリシーを維持する。
                    .anyRequest()
                    .authenticated());

    return http.build();
  }

  static AuthorizationManager<RequestAuthorizationContext> requireScopes(AuthScope... scopes) {

    Set<AuthScope> allowedScopes = Set.of(scopes);

    return (authentication, context) -> {
      Authentication current = authentication.get();

      boolean granted =
          current != null
              && current.isAuthenticated()
              && current.getPrincipal() instanceof AuthenticatedUser principal
              && allowedScopes.contains(principal.scope());

      return new AuthorizationDecision(granted);
    };
  }

  @Bean
  public JwtAuthenticationFilter jwtAuthenticationFilter(
      BearerTokenResolver bearerTokenResolver,
      JwtTokenProvider jwtTokenProvider,
      AuthenticatedUserService authenticatedUserService,
      SecurityErrorResponseWriter errorResponseWriter) {

    return new JwtAuthenticationFilter(
        bearerTokenResolver, jwtTokenProvider, authenticatedUserService, errorResponseWriter);
  }

  @Bean
  public FilterRegistrationBean<AuthRateLimitFilter> authRateLimitFilterRegistration(
      AuthRateLimitFilter authRateLimitFilter) {

    FilterRegistrationBean<AuthRateLimitFilter> registration =
        new FilterRegistrationBean<>(authRateLimitFilter);

    registration.setEnabled(false);

    return registration;
  }

  @Bean
  public FilterRegistrationBean<JwtAuthenticationFilter> jwtAuthenticationFilterRegistration(
      JwtAuthenticationFilter jwtAuthenticationFilter) {

    FilterRegistrationBean<JwtAuthenticationFilter> registration =
        new FilterRegistrationBean<>(jwtAuthenticationFilter);

    registration.setEnabled(false);

    return registration;
  }

  @Bean
  public PasswordEncoder passwordEncoder() {

    return PasswordEncoderFactories.createDelegatingPasswordEncoder();
  }
}
