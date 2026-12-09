package com.sisa.domain.user.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
@DisplayName("会員永続化テスト")
class UserRepositoryTest {

  @Autowired private UserRepository userRepository;

  @Autowired private EntityManager entityManager;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  @DisplayName("未認証の会員を正常に保存・取得できる")
  void savesAndFindsPendingUser() {
    User user = User.createPending("user@example.com", "テストユーザー");

    User savedUser = userRepository.saveAndFlush(user);
    Long userId = savedUser.getId();

    entityManager.clear();

    User foundUser = userRepository.findById(userId).orElseThrow();

    assertThat(foundUser.getEmail()).isEqualTo("user@example.com");
    assertThat(foundUser.getDisplayName()).isEqualTo("テストユーザー");
    assertThat(foundUser.getStatus()).isEqualTo(UserStatus.PENDING);
    assertThat(foundUser.getEmailVerifiedAt()).isNull();
    assertThat(foundUser.isActive()).isFalse();
  }

  @Test
  @DisplayName("メールアドレスを正規化して保存できる")
  void normalizesEmail() {
    User user = User.createPending("  USER@EXAMPLE.COM  ", "テスト");

    userRepository.saveAndFlush(user);
    entityManager.clear();

    User foundUser = userRepository.findByEmail("user@example.com").orElseThrow();

    assertThat(foundUser.getEmail()).isEqualTo("user@example.com");

    assertThat(userRepository.existsByEmail("user@example.com")).isTrue();
  }

  @Test
  @DisplayName("メール認証によって会員状態をACTIVEに変更できる")
  void verifiesEmail() {
    User user = userRepository.saveAndFlush(User.createPending("verify@example.com", "テスト"));

    Long userId = user.getId();

    LocalDateTime verifiedAt = LocalDateTime.of(2026, 12, 9, 3, 0);

    user.verifyEmail(verifiedAt);

    userRepository.flush();
    entityManager.clear();

    User foundUser = userRepository.findById(userId).orElseThrow();

    assertThat(foundUser.getStatus()).isEqualTo(UserStatus.ACTIVE);
    assertThat(foundUser.getEmailVerifiedAt()).isEqualTo(verifiedAt);
    assertThat(foundUser.isActive()).isTrue();
  }

  @Test
  @DisplayName("認証済み会員を作成できる")
  void createsVerifiedUser() {
    LocalDateTime verifiedAt = LocalDateTime.of(2026, 12, 9, 3, 0);

    User user = User.createVerified("google@example.com", "Googleユーザー", verifiedAt);

    Long userId = userRepository.saveAndFlush(user).getId();

    entityManager.clear();

    User foundUser = userRepository.findById(userId).orElseThrow();

    assertThat(foundUser.getStatus()).isEqualTo(UserStatus.ACTIVE);
    assertThat(foundUser.getEmailVerifiedAt()).isEqualTo(verifiedAt);
  }

  @Test
  @DisplayName("同じメールアドレスを重複して登録できない")
  void rejectsDuplicateEmail() {
    userRepository.saveAndFlush(User.createPending("duplicate@example.com", "ユーザー1"));

    User duplicate = User.createPending("DUPLICATE@EXAMPLE.COM", "ユーザー2");

    assertThatThrownBy(() -> userRepository.saveAndFlush(duplicate))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("メール認証日時のないACTIVE会員を登録できない")
  void rejectsActiveUserWithoutVerification() {
    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    """
          INSERT INTO users
              (email, display_name, status,
               created_at, updated_at)
          VALUES (?, ?, 'ACTIVE', NOW(6), NOW(6))
          """,
                    "invalid@example.com",
                    "不正な会員"))
        .isInstanceOfSatisfying(
            UncategorizedSQLException.class,
            exception -> {
              assertThat(exception.getSQLException().getErrorCode()).isEqualTo(3819);
              assertThat(exception.getSQLException().getSQLState()).isEqualTo("HY000");
              assertThat(exception.getSQLException().getMessage())
                  .contains("chk_users_active_email_verified");
            });
  }

  @Test
  @DisplayName("作成日時と更新日時が自動的に設定される")
  void setsAuditTimestamps() {
    User user = userRepository.saveAndFlush(User.createPending("audit@example.com", "テスト"));

    Long userId = user.getId();

    entityManager.clear();

    User foundUser = userRepository.findById(userId).orElseThrow();

    assertThat(foundUser.getCreatedAt()).isNotNull();
    assertThat(foundUser.getUpdatedAt()).isNotNull();
    assertThat(foundUser.getUpdatedAt()).isAfterOrEqualTo(foundUser.getCreatedAt());
  }
}
