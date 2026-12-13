package com.sisa.global.security;

import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.service.AuthenticatedUserService;
import jakarta.servlet.DispatcherType;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;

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
                    .anyRequest()
                    .authenticated());

    return http.build();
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
