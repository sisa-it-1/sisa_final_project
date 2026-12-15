package com.sisa.domain.auth.repository;

public enum RefreshTokenInitialSaveStatus {
  SAVED,
  TOKEN_COLLISION,
  FAMILY_COLLISION,
  EXPIRED
}
