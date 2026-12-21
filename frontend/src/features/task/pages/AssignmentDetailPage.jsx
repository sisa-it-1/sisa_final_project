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
        assignmentId={assignmentId} blocked={blocked} submit={write => flow.submit(write, query.refetch)} />}
      {/* 翻訳は保存済みの原文（state.detail）が対象。再読み込みで version が一致すれば結果を引き継ぐ */}
      {!hidden && <TaskTranslation kind="assignment" context={context} detail={state.detail}
        onReload={() => flow.reload(query.refetch)} reloading={state.phase === "reloading" || query.isFetching} />}
      {hidden && <Link className="underline" to="/assignments">{t("reportFlow.toAssignments")}</Link>}
    </div>
  )
}

function AssignmentEditor({ assignment, context, assignmentId, blocked, submit }) {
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
    <main className="mx-auto w-full max-w-3xl space-y-6 p-6">
      <header>
        <h1 className="text-2xl font-bold">{t("task.assignment.detail")}</h1>
        <p className="text-sm text-muted-foreground">{t("task.assignment.id")} — {assignment.id}</p>
      </header>

      <section className="space-y-2 rounded-lg border p-4">
        <h2 className="text-lg font-semibold">{assignment.title}</h2>
        <p>{t("task.statusLabel")} — {t([`reportFlow.assignmentStatus.${assignment.status}`, "common.unknownStatus"])}</p>
        <p>{t("reportFlow.assignment.branch")} — {assignment.branchId}</p>
        <p>
          {t("reportFlow.assignment.dueAt")} —{" "}
          {formatDateTime(assignment.dueAt, i18n.resolvedLanguage) ?? t("reportFlow.assignment.noDueAt")}
        </p>
        <p>{t("task.assignment.overdue")} — {t(assignment.overdue ? "reportFlow.yes" : "reportFlow.no")}</p>
        <p>{t("reportFlow.assignment.canSubmit")} — {t(assignment.canSubmit ? "reportFlow.yes" : "reportFlow.no")}</p>
        <p className="whitespace-pre-wrap">{assignment.content}</p>
      </section>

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

      <Link className="underline" to="/assignments">
        {t("reportFlow.toAssignments")}
      </Link>
    </main>
  )
}
