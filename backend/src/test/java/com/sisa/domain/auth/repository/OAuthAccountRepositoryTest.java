package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.entity.OAuthAccount;
import com.sisa.domain.auth.entity.OAuthProvider;
import com.sisa.domain.user.entity.User;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
@DisplayName("OAuth認証情報永続化テスト")
class OAuthAccountRepositoryTest {

  @Autowired private UserRepository userRepository;

  @Autowired private OAuthAccountRepository oauthAccountRepository;

  @Autowired private EntityManager entityManager;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  @DisplayName("Googleアカウントを正常に保存・取得できる")
  void savesAndFindsGoogleAccount() {
    User user = createVerifiedUser("google@example.com");

    OAuthAccount account = OAuthAccount.create(user, OAuthProvider.GOOGLE, "google-subject-001");

    oauthAccountRepository.saveAndFlush(account);

    Long userId = user.getId();

    entityManager.clear();

    OAuthAccount foundAccount =
        oauthAccountRepository
            .findByProviderAndProviderSubject(OAuthProvider.GOOGLE, "google-subject-001")
            .orElseThrow();

    assertThat(foundAccount.getId()).isNotNull();
    assertThat(foundAccount.getUser().getId()).isEqualTo(userId);
    assertThat(foundAccount.getProvider()).isEqualTo(OAuthProvider.GOOGLE);
    assertThat(foundAccount.getProviderSubject()).isEqualTo("google-subject-001");

    assertThat(
            oauthAccountRepository.existsByProviderAndProviderSubject(
                OAuthProvider.GOOGLE, "google-subject-001"))
        .isTrue();

    assertThat(oauthAccountRepository.existsByUser_IdAndProvider(userId, OAuthProvider.GOOGLE))
        .isTrue();
  }

  @Test
  @DisplayName("同一Googleアカウントを複数の会員に紐づけられない")
  void rejectsDuplicateProviderSubject() {
    User firstUser = createVerifiedUser("first@example.com");
    User secondUser = createVerifiedUser("second@example.com");

    oauthAccountRepository.saveAndFlush(
        OAuthAccount.create(firstUser, OAuthProvider.GOOGLE, "duplicate-subject"));

    OAuthAccount duplicate =
        OAuthAccount.create(secondUser, OAuthProvider.GOOGLE, "duplicate-subject");

    assertThatThrownBy(() -> oauthAccountRepository.saveAndFlush(duplicate))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("同一会員に複数のGoogleアカウントを紐づけられない")
  void rejectsDuplicateUserProvider() {
    User user = createVerifiedUser("multiple@example.com");

    oauthAccountRepository.saveAndFlush(
        OAuthAccount.create(user, OAuthProvider.GOOGLE, "first-subject"));

    OAuthAccount duplicate = OAuthAccount.create(user, OAuthProvider.GOOGLE, "second-subject");

    assertThatThrownBy(() -> oauthAccountRepository.saveAndFlush(duplicate))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("存在しない会員にOAuthアカウントを紐づけられない")
  void rejectsOAuthAccountWithoutUser() {
    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    """
          INSERT INTO oauth_accounts
              (user_id, provider, provider_subject,
               created_at, updated_at)
          VALUES (?, 'GOOGLE', ?, NOW(6), NOW(6))
          """,
                    -1L,
                    "invalid-subject"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private User createVerifiedUser(String email) {
    return userRepository.saveAndFlush(
        User.createVerified(email, "Googleユーザー", LocalDateTime.of(2026, 12, 9, 3, 0)));
  }
}
