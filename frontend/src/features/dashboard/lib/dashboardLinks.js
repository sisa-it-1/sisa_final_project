import { assignmentListPath } from "../../task/lib/taskListState.js"
import { reviewQueuePath } from "../../reports/lib/reportAssignmentFlow.js"

// Links from a dashboard branch card to the screens where the work is handled.
// - Assignment list (/assignments): available to every member; the backend filters by branch and
//   status within the same visibility scope as the dashboard.
// - Review queue for one branch (/app/reports?reviewBranchId=): only when the current company role is
//   confirmed as HQ_ADMIN ("all"). A MEMBER's branch roles are unknown, so no branch-specific review
//   link is offered; the IN_REVIEW assignment list is used instead.
// Zero counts get no shortcut. The backend still authorizes every request.
export function dashboardBranchLinks(branch, reviewMode) {
  const branchId = branch.branchId
  return {
    assignments: assignmentListPath({ branchId }),
    rejected: branch.rejectedCount > 0 ? assignmentListPath({ branchId, status: "REJECTED" }) : null,
    inReview: branch.inReviewCount > 0 ? assignmentListPath({ branchId, status: "IN_REVIEW" }) : null,
    reviewQueue: reviewMode === "all" && branch.inReviewCount > 0 ? reviewQueuePath(branchId) : null,
  }
}
