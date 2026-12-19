import { useState } from "react"
import { Link } from "react-router"
import { useTranslation } from "react-i18next"
import { Card, CardContent } from "@/components/ui/card"
import { Button } from "@/components/ui/button"
import { LoadingState } from "@/components/common/LoadingState"
import { ErrorState } from "@/components/common/ErrorState"
import { getApiErrorKey } from "@/api/errorMessages"
import { useAssignment } from "@/features/task/hooks/useAssignmentQueries"
import { reportAssignmentMode } from "../lib/reportAssignmentFlow"
import ReportSubmitForm from "./ReportSubmitForm"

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
  const { t } = useTranslation()
  const query = useAssignment(context, assignmentId)
  const [message, setMessage] = useState("")

  if (query.isPending) return <LoadingState />

  if (!query.data) {
    const status = query.error?.status
    const retry = ![401, 403, 404, 429].includes(status)
    return (
      <div className="space-y-4">
        <ErrorState
          message={t(getApiErrorKey(query.error))}
          onRetry={retry ? () => query.refetch({ cancelRefetch: false }) : undefined}
        />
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

          <p className="font-semibold break-words">{assignment.title}</p>

          <p className="text-sm">
            {t("reportFlow.assignment.branch")} — {assignment.branchId}
          </p>

          <p className="text-sm">
            {t("reportFlow.assignment.status")} —{" "}
            {t(`reportFlow.assignmentStatus.${assignment.status}`)}
          </p>

          <p className="text-sm">
            {t("reportFlow.assignment.dueAt")} —{" "}
            {assignment.dueAt ?? t("reportFlow.assignment.noDueAt")}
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
        />
      ) : (
        <p role="status">{t(`reportFlow.mode.${mode}`)}</p>
      )}
    </div>
  )
}
