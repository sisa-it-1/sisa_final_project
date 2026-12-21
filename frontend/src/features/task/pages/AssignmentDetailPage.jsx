import { useState } from "react"
import { useTranslation } from "react-i18next"
import { formatDateTime } from "@/lib/formatDateTime.js"
import { Link, useParams, useOutletContext } from "react-router"
import { useTaskWriteFlow } from "../hooks/useTaskWriteFlow.js"
import { TaskWriteFeedback } from "../components/TaskWriteFeedback"
import { isTaskAccessDenied } from "../lib/taskWriteFlow.js"
import { TaskQueryState } from "../components/TaskQueryState"
import TaskTranslation from "../components/TaskTranslation"
import { taskLongId } from "../lib/taskApiContract.js"
import { canChangeAssignment } from "../lib/taskActionPolicy.js"
import { reportSubmitPath, reportHistoryPath } from "../lib/taskActionPolicy.js"
import { useAssignment, useUpdateAssignee } from "../hooks/useAssignmentQueries"
import { useBranchNames } from "../hooks/useBranchNames.js"
import { DeadlineBadge, StatusBadge } from "@/components/common/StatusBadge"
import { assignmentDeadline } from "@/lib/workStatus.js"
import { cn } from "@/lib/utils"
import AssignmentReportSection from "@/features/reports/components/AssignmentReportSection"

export default function AssignmentDetailPage() {
  const { assignmentId } = useParams()
  const context = useOutletContext()
  return <AssignmentDetailRoute key={JSON.stringify([context?.userId, context?.tenantId, assignmentId])}
    context={context} assignmentId={assignmentId} />
}

function AssignmentDetailRoute({ context, assignmentId }) {
  const { t } = useTranslation()
  const query = useAssignment(context, assignmentId)
  if (!context?.tenantId) return <p>{t("task.noCompany")}</p>
  if (query.isPending || (query.isFetching && !query.isFetchedAfterMount)) return <p>{t("task.assignment.loading")}</p>
  if (!query.data && query.isError) return <TaskQueryState query={query} />
  if (!query.data) return <p>{t("task.assignment.notFound")}</p>
  return <AssignmentDetailSession query={query} context={context} assignmentId={assignmentId} />
}

function AssignmentDetailSession({ query, context, assignmentId }) {
  const { t } = useTranslation()
  const { flow, state } = useTaskWriteFlow(query.data)
  const blocked = state.phase !== "ready" || query.isError || query.isFetching || state.hidden
  const hidden = state.hidden || isTaskAccessDenied(query.error)
  return (
    <div className="mx-auto max-w-3xl space-y-4">
      <TaskWriteFeedback state={state} query={query} onReload={() => flow.reload(query.refetch)} />
      {!hidden && <AssignmentEditor key={state.revision} assignment={state.detail} context={context}
        assignmentId={assignmentId} blocked={blocked} submit={write => flow.submit(write, query.refetch)}
        dataUpdatedAt={query.dataUpdatedAt} />}
      {/* 翻訳は保存済みの原文（state.detail）が対象。再読み込みで version が一致すれば結果を引き継ぐ */}
      {!hidden && <TaskTranslation kind="assignment" context={context} detail={state.detail}
        onReload={() => flow.reload(query.refetch)} reloading={state.phase === "reloading" || query.isFetching} />}
      {hidden && <Link className="underline" to="/assignments">{t("reportFlow.toAssignments")}</Link>}
    </div>
  )
}

function AssignmentEditor({ assignment, context, assignmentId, blocked, submit, dataUpdatedAt }) {
  const { t, i18n } = useTranslation()
  const [membershipId, setMembershipId] = useState(
    assignment.assigneeMembershipId == null
      ? ""
      : String(assignment.assigneeMembershipId),
  )
  const updateAssignee = useUpdateAssignee(context, assignmentId)
  const canChange = canChangeAssignment(assignment.status)
  const submitPath = reportSubmitPath(assignment)
  const historyPath = submitPath ? null : reportHistoryPath(assignment)
  const hasReports = reportHistoryPath(assignment) !== null
  const deadline = assignmentDeadline(assignment, dataUpdatedAt)
  const branchName = useBranchNames(context)

  async function handleSubmit(event) {
    event.preventDefault()
    if (blocked || !canChange) return

    try {
      if (membershipId) taskLongId(membershipId, "assigneeMembershipId")
    } catch {
      window.alert(t("task.assignment.invalidAssignee"))
      return
    }

    await submit(() => updateAssignee.mutateAsync({
      version: assignment.version,
      assigneeMembershipId: membershipId ? membershipId : null,
    }))
  }

  return (
    <main className="mx-auto w-full max-w-3xl space-y-6 p-4 sm:p-6">
      <header className="space-y-3">
        <p className="text-sm font-medium text-muted-foreground">{t("task.assignment.detail")}</p>
        <h1 className="text-2xl font-bold wrap-anywhere">{assignment.title}</h1>
        <div className="flex flex-wrap items-center gap-2">
          <StatusBadge domain="assignment" status={assignment.status} />
          <DeadlineBadge state={deadline} />
        </div>
        <dl className="grid gap-x-6 gap-y-1 text-sm sm:grid-cols-[auto_1fr]">
          <dt className="text-muted-foreground">{t("task.assignment.branch")}</dt>
          <dd className="wrap-anywhere">{branchName(assignment.branchId)
            ?? t("task.assignment.branchFallback", { id: assignment.branchId })}</dd>
          <dt className="text-muted-foreground">{t("reportFlow.assignment.dueAt")}</dt>
          <dd className={cn(deadline === "overdue" && "font-medium text-red-700")}>
            {formatDateTime(assignment.dueAt, i18n.resolvedLanguage) ?? t("reportFlow.assignment.noDueAt")}
          </dd>
        </dl>
      </header>

      <section className="space-y-2 rounded-lg border bg-card p-4">
        <h2 className="text-base font-semibold">{t("task.content")}</h2>
        {assignment.content
          ? <p className="leading-relaxed whitespace-pre-wrap wrap-anywhere">{assignment.content}</p>
          : <p className="text-sm text-muted-foreground">{t("task.assignment.noContent")}</p>}
      </section>

      {(submitPath || historyPath) && (
        <div className="flex flex-wrap items-center gap-4">
          {submitPath && (
            <Link to={submitPath}
              className="inline-block rounded-md bg-primary px-4 py-2 text-primary-foreground">
              {t(assignment.status === "REJECTED" ? "reportFlow.mode.resubmitTitle" : "reportFlow.mode.submitTitle")}
            </Link>
          )}
          {historyPath && (
            <Link className="block underline" to={historyPath}>
              {t("task.assignment.historyLink")}
            </Link>
          )}
        </div>
      )}

      {canChange && (
        <form onSubmit={handleSubmit} className="space-y-4 rounded-lg border p-4">
          <h2 className="font-semibold">{t("task.assignment.changeAssignee")}</h2>
          <label className="block space-y-1">
            <span>{t("task.assignment.assigneeId")}</span>
            <input
              className="w-full rounded-md border p-2"
              value={membershipId}
              disabled={blocked}
              onChange={(event) => setMembershipId(event.target.value)}
              placeholder={t("task.assignment.assigneePlaceholder")}
            />
          </label>
          <button type="submit" disabled={blocked || updateAssignee.isPending}
            className="rounded-md bg-primary px-4 py-2 text-primary-foreground disabled:opacity-50">
            {t(updateAssignee.isPending ? "task.write.writing" : "task.assignment.changeAssignee")}
          </button>
        </form>
      )}

      {/* 報告の閲覧権限はサーバー（RPT-API-05/06）が判定する。報告がある状態のときだけ取得する */}
      {hasReports
        ? <AssignmentReportSection context={context} assignmentId={assignment.id} />
        : assignment.status === "ASSIGNED" && (
          <p className="rounded-lg border border-dashed p-4 text-sm text-muted-foreground">{t("task.assignment.noReportYet")}</p>
        )}

      <Link className="underline" to="/assignments">
        {t("reportFlow.toAssignments")}
      </Link>
    </main>
  )
}
