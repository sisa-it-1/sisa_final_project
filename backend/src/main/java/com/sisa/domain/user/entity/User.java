package com.sisa.domain.user.entity;

import com.sisa.global.common.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@Entity
@Table(name = "users")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User extends BaseTimeEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "email", nullable = false, length = 254)
  private String email;

  @Column(name = "display_name", nullable = false, length = 100)
  private String displayName;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "status", nullable = false, length = 20)
  private UserStatus status;

  @Column(name = "email_verified_at")
  private LocalDateTime emailVerifiedAt;

  private User(String email, String displayName, UserStatus status, LocalDateTime emailVerifiedAt) {

    this.email = normalizeEmail(email);
    this.displayName = Objects.requireNonNull(displayName).strip();
    this.status = status;
    this.emailVerifiedAt = emailVerifiedAt;
  }

  public static User createPending(String email, String displayName) {
    return new User(email, displayName, UserStatus.PENDING, null);
  }

  public static User createVerified(String email, String displayName, LocalDateTime verifiedAt) {

    return new User(email, displayName, UserStatus.ACTIVE, Objects.requireNonNull(verifiedAt));
  }

  public void verifyEmail(LocalDateTime verifiedAt) {
    if (status != UserStatus.PENDING) {
      throw new IllegalStateException("Only pending users can verify their email.");
    }

    this.emailVerifiedAt = Objects.requireNonNull(verifiedAt);
    this.status = UserStatus.ACTIVE;
  }

  public boolean isActive() {
    return status == UserStatus.ACTIVE;
  }

  public static String normalizeEmail(String email) {
    return Objects.requireNonNull(email).strip().toLowerCase(Locale.ROOT);
  }
}
