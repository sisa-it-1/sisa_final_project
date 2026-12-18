package com.sisa.domain.task.api;

import com.sisa.domain.task.service.AssignmentActor;

public interface AssignmentAccess {

  AssignmentView requireAccessible(AssignmentActor actor, Long assignmentId);
}
