package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.entity.LocalCredential;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
@DisplayName("ローカル認証情報永続化テスト")
class LocalCredentialRepositoryTest {

  @Autowired private UserRepository userRepository;

  @Autowired private LocalCredentialRepository localCredentialRepository;

  @Autowired private PasswordEncoder passwordEncoder;

  @Autowired private EntityManager entityManager;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  @DisplayName("会員に紐づくパスワードハッシュを保存・取得できる")
  void savesAndFindsLocalCredential() {
    User user = userRepository.saveAndFlush(User.createPending("local@example.com", "テスト"));

    String rawPassword = "TestPassword123!";
    String passwordHash = passwordEncoder.encode(rawPassword);

    LocalCredential credential = LocalCredential.create(user, passwordHash);

    localCredentialRepository.saveAndFlush(credential);

    Long userId = user.getId();

    entityManager.clear();

    LocalCredential foundCredential = localCredentialRepository.findById(userId).orElseThrow();

    assertThat(foundCredential.getUserId()).isEqualTo(userId);
    assertThat(foundCredential.getUser().getId()).isEqualTo(userId);

    assertThat(foundCredential.getPasswordHash()).isNotEqualTo(rawPassword).isEqualTo(passwordHash);

    assertThat(passwordEncoder.matches(rawPassword, foundCredential.getPasswordHash())).isTrue();
  }

  @Test
  @DisplayName("存在しない会員の認証情報を登録できない")
  void rejectsCredentialWithoutUser() {
    String passwordHash = passwordEncoder.encode("TestPassword123!");

    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    """
                INSERT INTO local_credentials
                    (user_id, password_hash, created_at, updated_at)
                VALUES (?, ?, NOW(6), NOW(6))
                """,
                    -1L,
                    passwordHash))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("同一会員のローカル認証情報を重複して登録できない")
  void rejectsDuplicateLocalCredential() {
    User user =
        userRepository.saveAndFlush(User.createPending("duplicate-local@example.com", "テスト"));

    String passwordHash = passwordEncoder.encode("TestPassword123!");

    localCredentialRepository.saveAndFlush(LocalCredential.create(user, passwordHash));

    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    """
                INSERT INTO local_credentials
                    (user_id, password_hash, created_at, updated_at)
                VALUES (?, ?, NOW(6), NOW(6))
                """,
                    user.getId(),
                    passwordHash))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("メールアドレスでLocal認証情報と会員を取得する")
  void findsCredentialByUserEmail() {

    LocalDateTime verifiedAt = LocalDateTime.of(2026, 12, 13, 10, 0);

    User user =
        userRepository.saveAndFlush(
            User.createVerified("login-local@example.com", "ログインテスト", verifiedAt));

    Long userId = user.getId();

    String rawPassword = "TestPassword123!";

    String passwordHash = passwordEncoder.encode(rawPassword);

    localCredentialRepository.saveAndFlush(LocalCredential.create(user, passwordHash));

    entityManager.clear();

    LocalCredential found =
        localCredentialRepository.findByUserEmail("login-local@example.com").orElseThrow();

    assertThat(found.getUserId()).isEqualTo(userId);

    assertThat(
            entityManager
                .getEntityManagerFactory()
                .getPersistenceUnitUtil()
                .isLoaded(found, "user"))
        .isTrue();

    assertThat(found.getUser().getEmail()).isEqualTo("login-local@example.com");

    assertThat(found.getUser().getStatus()).isEqualTo(UserStatus.ACTIVE);

    assertThat(found.getUser().getEmailVerifiedAt()).isEqualTo(verifiedAt);

    assertThat(found.getPasswordHash()).isEqualTo(passwordHash).isNotEqualTo(rawPassword);

    assertThat(passwordEncoder.matches(rawPassword, found.getPasswordHash())).isTrue();
  }

  @Test
  @DisplayName("存在しないメールアドレスの認証情報は取得できない")
  void returnsEmptyForUnknownEmail() {

    assertThat(localCredentialRepository.findByUserEmail("unknown-login@example.com")).isEmpty();
  }

  @Test
  @DisplayName("Local認証情報が存在しない会員は取得対象外となる")
  void returnsEmptyForUserWithoutCredential() {

    User user =
        userRepository.saveAndFlush(
            User.createVerified(
                "without-local@example.com", "ローカル認証なし", LocalDateTime.of(2026, 12, 13, 10, 0)));

    entityManager.clear();

    assertThat(userRepository.findByEmail(user.getEmail())).isPresent();

    assertThat(localCredentialRepository.findByUserEmail(user.getEmail())).isEmpty();
  }
}
