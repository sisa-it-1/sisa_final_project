package com.sisa.domain.task.service;

public record TaskActor(Long userId, Long tenantId, TaskRole role) {

  public TaskActor {
    if (userId == null || userId <= 0) {
      throw new IllegalArgumentException("User ID must be positive.");
    }

    if (tenantId == null || tenantId <= 0) {
      throw new IllegalArgumentException("Tenant ID must be positive.");
    }

    if (role == null) {
      throw new IllegalArgumentException("Task role is required.");
    }
  }
}
