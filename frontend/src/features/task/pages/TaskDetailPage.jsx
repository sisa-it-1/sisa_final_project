import { useState } from "react"
import { useTranslation } from "react-i18next"
import { Link, useParams, useOutletContext } from "react-router"
import { useTaskWriteFlow } from "../hooks/useTaskWriteFlow.js"
import { TaskWriteFeedback } from "../components/TaskWriteFeedback"
import { isTaskAccessDenied } from "../lib/taskWriteFlow.js"
import { TaskQueryState } from "../components/TaskQueryState"
import TaskTranslation from "../components/TaskTranslation"
import { taskLongId } from "../lib/taskApiContract.js"
import { canMutateDraft } from "../lib/taskActionPolicy.js"
import {
  useCancelTask,
  usePublishTask,
  useTask,
  useUpdateTask,
} from "../hooks/useTaskQueries"

export default function TaskDetailPage() {
  const { taskId } = useParams()
  const context = useOutletContext()
  return <TaskDetailRoute key={JSON.stringify([context?.userId, context?.tenantId, taskId])}
    context={context} taskId={taskId} />
}

function TaskDetailRoute({ context, taskId }) {
  const { t } = useTranslation()
  const query = useTask(context, taskId)
  if (!context?.tenantId) return <p>{t("task.noCompany")}</p>
  if (query.isPending || (query.isFetching && !query.isFetchedAfterMount)) return <p>{t("task.loading")}</p>
  if (!query.data && query.isError) {
    return <TaskQueryState query={query} />
  }
  if (!query.data) return <p>{t("task.errors.notFound")}</p>

  return <TaskDetailSession query={query} context={context} taskId={taskId} />
}

function TaskDetailSession({ query, context, taskId }) {
  const { t } = useTranslation()
  const { flow, state } = useTaskWriteFlow(query.data)
  const blocked = state.phase !== "ready" || query.isError || query.isFetching || state.hidden
  const hidden = state.hidden || isTaskAccessDenied(query.error)
  return (
    <div className="mx-auto max-w-3xl space-y-4">
      <TaskWriteFeedback state={state} query={query} onReload={() => flow.reload(query.refetch)} />
      {!hidden && <TaskDetailEditor key={state.revision} task={state.detail} context={context} taskId={taskId}
        blocked={blocked} submit={write => flow.submit(write, query.refetch)} />}
      {/* 翻訳は保存済みの原文（state.detail）が対象。再読み込みで version が一致すれば結果を引き継ぐ */}
      {!hidden && <TaskTranslation kind="task" context={context} detail={state.detail}
        onReload={() => flow.reload(query.refetch)} reloading={state.phase === "reloading" || query.isFetching} />}
      {hidden && <Link className="underline" to="/tasks">{t("task.backToList")}</Link>}
    </div>
  )
}

function TaskDetailEditor({ task, context, taskId, blocked, submit }) {
  const { t } = useTranslation()
  const [title, setTitle] = useState(task.title ?? "")
  const [content, setContent] = useState(task.content ?? "")
  const [dueAt, setDueAt] = useState(task.dueAt?.slice(0, 16) ?? "")
  const [branchIds, setBranchIds] = useState("")

  const updateTask = useUpdateTask(context, taskId)
  const publishTask = usePublishTask(context, taskId)
  const cancelTask = useCancelTask(context, taskId)

  const isDraft = canMutateDraft(task.status)

  async function handleUpdate(event) {
    event.preventDefault()
    if (blocked || !isDraft) return
    await submit(() => updateTask.mutateAsync({
      version: task.version,
      title,
      content,
      dueAt: dueAt.length === 16 ? `${dueAt}:00` : dueAt,
    }))
  }

  async function handlePublish() {
    if (blocked || !isDraft) return
    const ids = branchIds.split(",").map(value => value.trim()).filter(Boolean)
    try {
      if (!ids.length || new Set(ids).size !== ids.length) throw new TypeError("Invalid branches")
      ids.forEach(id => taskLongId(id, "branchId"))
    } catch {
      window.alert(t("task.errors.invalidBranchIds"))
      return
    }
    await submit(() => publishTask.mutateAsync({ version: task.version, branchIds: ids }))
  }

  async function handleCancel() {
    if (blocked || !isDraft || !window.confirm(t("task.cancelConfirm"))) return
    await submit(() => cancelTask.mutateAsync({ version: task.version }))
  }

  return (
    <div className="mx-auto w-full max-w-3xl space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
        <div className="min-w-0">
          <h1 className="text-2xl font-bold">{t("task.detail")}</h1>
          <p className="text-sm text-muted-foreground">{t("task.id")} — {task.id}</p>
        </div>
        <Link className="underline" to="/tasks">{t("task.backToList")}</Link>
      </div>

      <p>{t("task.statusLabel")} — {t([`task.status.${task.status}`, "common.unknownStatus"])}</p>

      <form onSubmit={handleUpdate} className="space-y-4">
        <label className="block space-y-1">
          <span>{t("task.title")}</span>
          <input className="w-full rounded-md border p-2" value={title}
            onChange={(event) => setTitle(event.target.value)}
            maxLength={200} required disabled={blocked || !isDraft} />
        </label>

        <label className="block space-y-1">
          <span>{t("task.content")}</span>
          <textarea className="w-full rounded-md border p-2" value={content}
            onChange={(event) => setContent(event.target.value)}
            maxLength={10000} rows={6} disabled={blocked || !isDraft} />
        </label>

        <label className="block space-y-1">
          <span>{t("reportFlow.assignment.dueAt")}</span>
          <input className="w-full rounded-md border p-2" type="datetime-local"
            value={dueAt} onChange={(event) => setDueAt(event.target.value)}
            required disabled={blocked || !isDraft} />
        </label>

        {isDraft && (
          <button className="rounded-md bg-primary px-4 py-2 text-primary-foreground"
            type="submit" disabled={blocked || updateTask.isPending}>
            {t(updateTask.isPending ? "task.saving" : "task.save")}
          </button>
        )}
      </form>

      {isDraft && (
        <section className="space-y-3 border-t pt-4">
          <h2 className="font-semibold">{t("task.publishHeading")}</h2>
          <label className="block space-y-1">
            <span>{t("task.publishBranches")}</span>
            <input className="w-full rounded-md border p-2" value={branchIds}
              onChange={(event) => setBranchIds(event.target.value)}
              placeholder={t("task.branchExample")} disabled={blocked} />
          </label>
          <button type="button" onClick={handlePublish} disabled={blocked || publishTask.isPending}
            className="rounded-md bg-primary px-4 py-2 text-primary-foreground">
            {t(publishTask.isPending ? "task.publishing" : "task.publish")}
          </button>
        </section>
      )}

      {isDraft && (
        <section className="border-t pt-4">
          <button type="button" onClick={handleCancel} disabled={blocked || cancelTask.isPending}
            className="rounded-md border px-4 py-2">
            {t(cancelTask.isPending ? "task.cancelling" : "task.cancelTask")}
          </button>
        </section>
      )}
    </div>
  )
}
