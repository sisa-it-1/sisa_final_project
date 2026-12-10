package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.entity.OAuthAccount;
import com.sisa.domain.auth.entity.OAuthProvider;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OAuthAccountRepository extends JpaRepository<OAuthAccount, Long> {

  Optional<OAuthAccount> findByProviderAndProviderSubject(
      OAuthProvider provider, String providerSubject);

  boolean existsByProviderAndProviderSubject(OAuthProvider provider, String providerSubject);

  boolean existsByUser_IdAndProvider(Long userId, OAuthProvider provider);
}
