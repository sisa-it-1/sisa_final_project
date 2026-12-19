package com.sisa.domain.dashboard.dto;

import java.util.List;

public record DashboardResponse(List<DashboardBranchResponse> branches) {
  public DashboardResponse {
    branches = List.copyOf(branches);
  }
}
