package com.sisa.domain.auth.service;

import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.AuthenticatedUser;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/** Extracts the verified session without parsing client-provided identity data. */
@Component
public class AuthenticatedSessionResolver {

  public AuthenticatedSession resolve(Authentication authentication) {

    if (!(authentication instanceof UsernamePasswordAuthenticationToken token)
        || !token.isAuthenticated()
        || !(token.getPrincipal() instanceof AuthenticatedUser principal)
        || !(token.getDetails() instanceof AuthenticatedSession session)) {
      throw invalidAuthentication();
    }

    if (!principal.userId().equals(session.userId())
        || !principal.tenantContext().equals(session.tenantContext())) {
      throw invalidAuthentication();
    }

    return session;
  }

  private static BadCredentialsException invalidAuthentication() {
    return new BadCredentialsException("Invalid authenticated session.");
  }
}
