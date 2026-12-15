package com.sisa.domain.auth.config;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.auth.login.cookie")
public record LoginCookieProperties(@NotNull Boolean secure) {}
