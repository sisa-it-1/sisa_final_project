import { useState } from "react"
import { Link } from "react-router"
import { useTranslation } from "react-i18next"
import { formatDateTime } from "@/lib/formatDateTime.js"
import { Card, CardContent } from "@/components/ui/card"
import { Button } from "@/components/ui/button"
import { LoadingState } from "@/components/common/LoadingState"
import { useAssignment } from "@/features/task/hooks/useAssignmentQueries"
import { useBranchNames } from "@/features/task/hooks/useBranchNames.js"
import { DeadlineBadge, StatusBadge } from "@/components/common/StatusBadge"
import { assignmentDeadline } from "@/lib/workStatus.js"
import { reportAssignmentMode } from "../lib/reportAssignmentFlow"
import ReportSubmitForm from "./ReportSubmitForm"
import ReportQueryFallback from "./ReportQueryFallback"

// 할당 ID가 없거나 올바르지 않을 때 할당 목록으로 안내한다
export function ReportAssignmentGuide() {
  const { t } = useTranslation()

  return (
    <Card>
      <CardContent className="space-y-4">
        <p role="status">{t("reportFlow.noAssignment")}</p>
        <Button asChild>
          <Link to="/assignments">{t("reportFlow.toAssignments")}</Link>
        </Button>
      </CardContent>
    </Card>
  )
}

// 할당 상세를 조회해 보고 대상 업무를 표시하고, 제출 가능할 때만 제출 폼을 연다
export default function ReportAssignmentPanel({
  scope,
  context,
  assignmentId,
}) {
  const { t, i18n } = useTranslation()
  const query = useAssignment(context, assignmentId)
  const [message, setMessage] = useState("")
  const branchName = useBranchNames(context)

  if (query.isPending) return <LoadingState />

  if (!query.data) {
    const status = query.error?.status
    const retry = ![401, 403, 404, 429].includes(status)
    return (
      <div className="space-y-4">
        <ReportQueryFallback query={query} retry={retry} />
        <Link className="underline" to="/assignments">
          {t("reportFlow.toAssignments")}
        </Link>
      </div>
    )
  }

  const assignment = query.data
  const mode = reportAssignmentMode(assignment)
  const formOpen = mode === "submit" || mode === "resubmit"

  return (
    <div className="space-y-4">
      <Card>
        <CardContent className="space-y-2">
          <h2 className="text-lg font-semibold">
            {t("reportFlow.assignment.heading")}
          </h2>

          <div className="flex flex-wrap items-center gap-2">
            <p className="font-semibold break-words">{assignment.title}</p>
            <StatusBadge domain="assignment" status={assignment.status} />
            <DeadlineBadge state={assignmentDeadline(assignment, query.dataUpdatedAt)} />
          </div>

          <p className="text-sm">
            {t("task.assignment.branch")} —{" "}
            {branchName(assignment.branchId) ?? t("task.assignment.branchFallback", { id: assignment.branchId })}
          </p>

          <p className="text-sm">
            {t("reportFlow.assignment.dueAt")} —{" "}
            {formatDateTime(assignment.dueAt, i18n.resolvedLanguage) ?? t("reportFlow.assignment.noDueAt")}
          </p>

          <p className="text-sm">
            {t("reportFlow.assignment.canSubmit")} —{" "}
            {t(assignment.canSubmit ? "reportFlow.yes" : "reportFlow.no")}
          </p>

          <Link
            className="inline-block text-sm underline"
            to={`/assignments/${assignment.id}`}
          >
            {t("reportFlow.toAssignmentDetail")}
          </Link>
        </CardContent>
      </Card>

      {message && (
        <p role="status" className="text-success">
          {t(message)}
        </p>
      )}

      {mode === "resubmit" && (
        <p role="status">{t("reportFlow.mode.resubmitNotice")}</p>
      )}

      {formOpen ? (
        <ReportSubmitForm
          key={assignment.id}
          scope={scope}
          context={context}
          assignment={assignment}
          refreshing={query.isFetching}
          resubmit={mode === "resubmit"}
          onSubmitted={() => setMessage("reports.success")}
          onOutcome={setMessage}
        />
      ) : (
        <p role="status">{t(`reportFlow.mode.${mode}`)}</p>
      )}
    </div>
  )
}
