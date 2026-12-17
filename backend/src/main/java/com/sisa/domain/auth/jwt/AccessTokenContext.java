package com.sisa.domain.auth.jwt;

import com.sisa.global.security.AuthScope;
import com.sisa.global.security.TenantContext;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;

public record AccessTokenContext(TenantContext tenantContext, UUID sessionId) {

  private static final String SCOPE_CLAIM = "scope";

  private static final String TENANT_ID_CLAIM = "tenant_id";

  private static final String SESSION_ID_CLAIM = "sid";

  public AccessTokenContext {

    if (tenantContext == null) {

      throw new IllegalArgumentException("Tenant context must not be null.");
    }

    if (sessionId == null) {

      throw new IllegalArgumentException("Session ID must not be null.");
    }
  }

  public JwtClaimsSet.Builder writeTo(JwtClaimsSet.Builder builder) {

    return builder.claims(
        claims -> {
          claims.put(SCOPE_CLAIM, tenantContext.scope().name());

          claims.put(SESSION_ID_CLAIM, sessionId.toString());

          if (tenantContext.scope() == AuthScope.ACCOUNT) {

            claims.remove(TENANT_ID_CLAIM);

          } else {

            claims.put(TENANT_ID_CLAIM, tenantContext.tenantId().toString());
          }
        });
  }

  public static AccessTokenContext fromClaims(Map<String, ?> claims) {

    if (claims == null) {

      throw invalidContext();
    }

    Object scope = claims.get(SCOPE_CLAIM);

    UUID sessionId = parseSessionId(claims.get(SESSION_ID_CLAIM));

    if (AuthScope.ACCOUNT.name().equals(scope)) {

      if (claims.containsKey(TENANT_ID_CLAIM)) {

        throw invalidContext();
      }

      return new AccessTokenContext(TenantContext.account(), sessionId);
    }

    if (AuthScope.TENANT.name().equals(scope)) {

      Long tenantId = parseTenantId(claims.get(TENANT_ID_CLAIM));

      return new AccessTokenContext(TenantContext.tenant(tenantId), sessionId);
    }

    throw invalidContext();
  }

  private static Long parseTenantId(Object value) {

    if (!(value instanceof String tenantId) || !tenantId.matches("[1-9][0-9]{0,18}")) {

      throw invalidContext();
    }

    try {

      return Long.valueOf(tenantId);

    } catch (NumberFormatException exception) {

      throw invalidContext();
    }
  }

  private static UUID parseSessionId(Object value) {

    if (!(value instanceof String sessionId) || sessionId.length() != 36) {

      throw invalidContext();
    }

    UUID uuid;

    try {

      uuid = UUID.fromString(sessionId);

    } catch (IllegalArgumentException exception) {

      throw invalidContext();
    }

    if (!uuid.toString().equals(sessionId)) {

      throw invalidContext();
    }

    return uuid;
  }

  private static IllegalArgumentException invalidContext() {

    return new IllegalArgumentException("Invalid access token context.");
  }

  @Override
  public String toString() {

    return "AccessTokenContext[REDACTED]";
  }
}
