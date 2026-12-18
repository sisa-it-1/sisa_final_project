package com.sisa.domain.organization.error;

import com.sisa.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum OrganizationErrorCode implements ErrorCode {
  NOT_FOUND(
      HttpStatus.NOT_FOUND, "ORG_NOT_FOUND", "The requested organization resource was not found."),

  MEMBERSHIP_REQUIRED(
      HttpStatus.FORBIDDEN, "ORG_MEMBERSHIP_REQUIRED", "An active membership is required."),

  FORBIDDEN(
      HttpStatus.FORBIDDEN, "ORG_FORBIDDEN", "You do not have permission to perform this action."),

  BRANCH_CONFLICT(
      HttpStatus.CONFLICT, "ORG_BRANCH_CONFLICT", "A branch with the same name already exists."),

  INVITATION_CONFLICT(
      HttpStatus.CONFLICT,
      "ORG_INVITATION_CONFLICT",
      "An active invitation already exists for this email."),

  STATE_CONFLICT(HttpStatus.CONFLICT, "ORG_STATE_CONFLICT", "The invitation is no longer pending."),

  INVITATION_INVALID(
      HttpStatus.BAD_REQUEST, "ORG_INVITATION_INVALID", "The invitation is invalid or expired."),

  INVITATION_FORBIDDEN(
      HttpStatus.FORBIDDEN, "ORG_INVITATION_FORBIDDEN", "This invitation cannot be accepted."),

  MEMBERSHIP_CONFLICT(
      HttpStatus.CONFLICT,
      "ORG_MEMBERSHIP_CONFLICT",
      "The current membership conflicts with this change.");

  private final HttpStatus status;
  private final String code;
  private final String message;
}
