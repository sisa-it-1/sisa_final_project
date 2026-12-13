package com.sisa.domain.auth.error;

public class InitialVerificationCodeUnavailableException extends RuntimeException {

  public InitialVerificationCodeUnavailableException() {
    super("Initial email verification code cannot be issued.");
  }
}
