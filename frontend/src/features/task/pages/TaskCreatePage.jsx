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
  const [errorMessage, setErrorMessage] = useState("")

  const createMutation = useCreateTask(context)

  async function handleSubmit(event) {
    event.preventDefault()
    if (blocked) return
    setErrorMessage("")

    if (!ready || !title.trim() || !dueAt || title.trim().length > 200 || content.length > 10000) {
      setErrorMessage(t("task.errors.invalidCreate"))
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
      <PageHeader title="작업 생성" description="새로운 작업을 등록합니다." />

      <form onSubmit={handleSubmit} className="space-y-5 rounded-xl border bg-card p-5">
        <div className="space-y-2">
          <label htmlFor="task-title" className="text-sm font-medium">작업 제목</label>
          <Input
            id="task-title"
            disabled={blocked}
            value={title}
            onChange={event => setTitle(event.target.value)}
            maxLength={200}
            required
            placeholder="작업 제목을 입력하세요"
          />
        </div>

        <div className="space-y-2">
          <label htmlFor="task-content" className="text-sm font-medium">작업 내용</label>
          <Textarea
            id="task-content"
            disabled={blocked}
            value={content}
            onChange={event => setContent(event.target.value)}
            maxLength={10000}
            rows={6}
            placeholder="작업 내용을 입력하세요"
          />
        </div>

        <div className="space-y-2">
          <label htmlFor="task-due" className="text-sm font-medium">마감일</label>
          <Input
            id="task-due"
            disabled={blocked}
            type="datetime-local"
            value={dueAt}
            onChange={event => setDueAt(event.target.value)}
            required
          />
        </div>

        {errorMessage && (
          <p role="alert" className="text-sm text-destructive">{errorMessage}</p>
        )}

        {state.errorKey && <p role="alert" className="text-sm text-destructive">{t(state.errorKey)}</p>}
        {["uncertain", "denied", "created"].includes(state.phase) && (
          <p role="alert" className="text-sm text-destructive">{t(`task.creation.${state.phase}`)}</p>
        )}

        <div className="flex justify-end gap-2">
          <Button type="button" variant="outline" onClick={() => navigate("/tasks")}>
            취소
          </Button>
          <Button type="submit" disabled={blocked || createMutation.isPending}>
            {createMutation.isPending ? "저장 중..." : "작업 생성"}
          </Button>
        </div>
      </form>
    </div>
  )
}
