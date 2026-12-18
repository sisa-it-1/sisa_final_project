package com.sisa.domain.organization.dto.request;

import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import org.hibernate.validator.constraints.CodePointLength;

@Getter
public class BranchUpdateRequest {
  @NotBlank @CodePointLength(max = 100)
  private String name;

  @CodePointLength(max = 255)
  private String address;

  private boolean addressProvided;

  public void setName(String name) {
    this.name = name == null ? null : name.strip();
  }

  @JsonSetter("address")
  public void setAddress(String address) {
    this.address = address;
    this.addressProvided = true;
  }
}
