package com.sisa.domain.task.api;

import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.service.AssignmentActor;

public interface AssignmentTransitions {

  void transition(
      AssignmentActor actor,
      Long assignmentId,
      TaskAssignmentStatus expected,
      TaskAssignmentStatus next,
      Long expectedVersion);
}
