package com.sisa.domain.task.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;

@Getter
public class AssigneeUpdateRequest {

  private Long assigneeMembershipId;

  @NotNull @PositiveOrZero private Long version;

  private boolean assigneeMembershipIdProvided;

  @JsonSetter("assigneeMembershipId")
  public void setAssigneeMembershipId(Long assigneeMembershipId) {
    this.assigneeMembershipIdProvided = true;
    this.assigneeMembershipId = assigneeMembershipId;
  }

  public void setVersion(Long version) {
    this.version = version;
  }
}
