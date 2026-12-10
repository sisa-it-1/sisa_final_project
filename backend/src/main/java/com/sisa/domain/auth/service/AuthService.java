package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.response.SignupResponse;
import com.sisa.domain.auth.verification.VerificationDeliveryStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AuthService {

  private final SignupTransactionService signupTransactionService;

  @Transactional(propagation = Propagation.NEVER)
  public SignupResponse signup(SignupRequest request) {
    SignupTransactionResult result = signupTransactionService.signup(request);

    return new SignupResponse(
        result.userId(),
        result.email(),
        result.displayName(),
        result.status(),
        VerificationDeliveryStatus.NOT_SENT);
  }
}
