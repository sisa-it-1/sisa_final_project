import { useState } from "react"
import { useNavigate, useOutletContext } from "react-router"
import { useTranslation } from "react-i18next"
import { useTaskCreationFlow } from "../hooks/useTaskCreationFlow.js"
import { taskQueryScope } from "../lib/taskQueryScope.js"
import { PageHeader } from "@/components/layout/PageHeader"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import { useCreateTask } from "../hooks/useTaskQueries"

export default function TaskCreatePage() {
  const context = useOutletContext()
  return <TaskCreateSession key={JSON.stringify([context?.userId, context?.tenantId])} context={context} />
}

function TaskCreateSession({ context }) {
  const navigate = useNavigate()
  const { t } = useTranslation()
  const { ready } = taskQueryScope(context)
  const { flow, state } = useTaskCreationFlow()
  const blocked = !ready || state.phase !== "ready"
  const [title, setTitle] = useState("")
  const [content, setContent] = useState("")
  const [dueAt, setDueAt] = useState("")
  const [errorKey, setErrorKey] = useState("")

  const createMutation = useCreateTask(context)

  async function handleSubmit(event) {
    event.preventDefault()
    if (blocked) return
    setErrorKey("")

    if (!ready || !title.trim() || !dueAt || title.trim().length > 200 || content.length > 10000) {
      setErrorKey("task.errors.invalidCreate")
      return
    }

    await flow.submit(() => createMutation.mutateAsync({
      title: title.trim(),
      content,
      dueAt: dueAt.length === 16 ? `${dueAt}:00` : dueAt,
    }), result => navigate(`/tasks/${result.id}`))
  }

  return (
    <div className="mx-auto max-w-2xl space-y-6">
      <PageHeader title={t("task.create")} description={t("task.createDescription")} />

      <form onSubmit={handleSubmit} className="space-y-5 rounded-xl border bg-card p-5">
        <div className="space-y-2">
          <label htmlFor="task-title" className="text-sm font-medium">{t("task.title")}</label>
          <Input
            id="task-title"
            disabled={blocked}
            value={title}
            onChange={event => setTitle(event.target.value)}
            maxLength={200}
            required
            placeholder={t("task.titlePlaceholder")}
          />
        </div>

        <div className="space-y-2">
          <label htmlFor="task-content" className="text-sm font-medium">{t("task.content")}</label>
          <Textarea
            id="task-content"
            disabled={blocked}
            value={content}
            onChange={event => setContent(event.target.value)}
            maxLength={10000}
            rows={6}
            placeholder={t("task.contentPlaceholder")}
          />
        </div>

        <div className="space-y-2">
          <label htmlFor="task-due" className="text-sm font-medium">{t("reportFlow.assignment.dueAt")}</label>
          <Input
            id="task-due"
            disabled={blocked}
            type="datetime-local"
            value={dueAt}
            onChange={event => setDueAt(event.target.value)}
            required
          />
        </div>

        {errorKey && (
          <p role="alert" className="text-sm text-destructive">{t(errorKey)}</p>
        )}

        {state.errorKey && <p role="alert" className="text-sm text-destructive">{t(state.errorKey)}</p>}
        {["uncertain", "denied", "created"].includes(state.phase) && (
          <p role="alert" className="text-sm text-destructive">{t(`task.creation.${state.phase}`)}</p>
        )}

        <div className="flex justify-end gap-2">
          <Button type="button" variant="outline" onClick={() => navigate("/tasks")}>
            {t("task.cancel")}
          </Button>
          <Button type="submit" disabled={blocked || createMutation.isPending}>
            {t(createMutation.isPending ? "task.saving" : "task.create")}
          </Button>
        </div>
      </form>
    </div>
  )
}
