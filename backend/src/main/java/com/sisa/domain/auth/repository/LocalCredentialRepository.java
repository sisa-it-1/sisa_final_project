package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.entity.LocalCredential;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LocalCredentialRepository extends JpaRepository<LocalCredential, Long> {}
