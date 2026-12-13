package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.entity.LocalCredential;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LocalCredentialRepository extends JpaRepository<LocalCredential, Long> {

  @Query(
      """
      SELECT c
      FROM LocalCredential c
      JOIN FETCH c.user u
      WHERE u.email = :email
      """)
  Optional<LocalCredential> findByUserEmail(@Param("email") String email);
}
