package com.sisa.domain.auth.entity;

import com.sisa.domain.user.entity.User;
import com.sisa.global.common.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(name = "local_credentials")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LocalCredential extends BaseTimeEntity {

  @Id
  @Column(name = "user_id")
  private Long userId;

  @MapsId
  @OneToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "user_id", nullable = false)
  private User user;

  @Column(name = "password_hash", nullable = false, length = 255)
  private String passwordHash;

  private LocalCredential(User user, String passwordHash) {
    this.user = Objects.requireNonNull(user);
    this.passwordHash = Objects.requireNonNull(passwordHash);
  }

  public static LocalCredential create(User user, String passwordHash) {

    return new LocalCredential(user, passwordHash);
  }
}
