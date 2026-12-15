package com.sisa;

import java.util.Base64;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class FinalProjectApplication {

  private static int getDecodedLength(String value) {
    if (value == null) {
      return -1;
    }

    try {
      return Base64.getDecoder().decode(value).length;
    } catch (IllegalArgumentException e) {
      return -1;
    }
  }

  public static void main(String[] args) {

    System.out.println(
        "AUTH 키 바이트: " + getDecodedLength(System.getenv("AUTH_RATE_LIMIT_HMAC_SECRET")));

    System.out.println(
        "EMAIL 키 바이트: " + getDecodedLength(System.getenv("EMAIL_VERIFICATION_HMAC_SECRET")));

    SpringApplication.run(FinalProjectApplication.class, args);
  }
}
