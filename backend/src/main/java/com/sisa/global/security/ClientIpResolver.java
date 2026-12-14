package com.sisa.global.security;

import com.sisa.domain.auth.config.AuthRateLimitProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.util.Enumeration;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class ClientIpResolver {

  private static final String REAL_IP_HEADER = "X-Real-IP";

  private static final int MAX_IP_LENGTH = 45;

  private static final Pattern IPV4_PATTERN =
      Pattern.compile("(?:0|[1-9][0-9]{0,2})" + "(?:\\.(?:0|[1-9][0-9]{0,2})){3}");

  private static final Pattern IPV6_PATTERN = Pattern.compile("[0-9a-fA-F:.]+");

  private final Set<String> trustedProxies;

  public ClientIpResolver(AuthRateLimitProperties properties) {

    this.trustedProxies =
        properties.trustedProxies().stream()
            .map(ClientIpResolver::normalizeTrustedProxy)
            .collect(Collectors.toUnmodifiableSet());
  }

  public String resolve(HttpServletRequest request) {

    String remoteAddress = normalizeIp(request.getRemoteAddr());

    if (remoteAddress == null) {
      throw new IllegalStateException("Remote address is not a valid IP literal.");
    }

    if (!trustedProxies.contains(remoteAddress)) {
      return remoteAddress;
    }

    String forwardedAddress = resolveForwardedAddress(request);

    return forwardedAddress == null ? remoteAddress : forwardedAddress;
  }

  private static String resolveForwardedAddress(HttpServletRequest request) {

    Enumeration<String> headers = request.getHeaders(REAL_IP_HEADER);

    if (headers == null || !headers.hasMoreElements()) {
      return null;
    }

    String value = headers.nextElement();

    if (headers.hasMoreElements()) {
      return null;
    }

    return normalizeIp(value);
  }

  private static String normalizeTrustedProxy(String value) {

    String normalized = normalizeIp(value);

    if (normalized == null) {
      throw new IllegalArgumentException("Trusted proxy must be a valid IP literal.");
    }

    return normalized;
  }

  private static String normalizeIp(String value) {

    if (value == null || value.isBlank() || value.length() > MAX_IP_LENGTH) {
      return null;
    }

    if (value.contains(":")) {

      if (!IPV6_PATTERN.matcher(value).matches()) {
        return null;
      }

    } else {

      if (!IPV4_PATTERN.matcher(value).matches()) {
        return null;
      }
    }

    try {

      return InetAddress.ofLiteral(value).getHostAddress();

    } catch (IllegalArgumentException exception) {

      return null;
    }
  }
}
