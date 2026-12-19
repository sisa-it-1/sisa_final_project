import { useState } from "react"
import { Link, useParams, useSearchParams } from "react-router"
import {
  useCancelTask,
  usePublishTask,
  useTask,
  useUpdateTask,
} from "../hooks/useTaskQueries"

export default function TaskDetailPage() {
  const { taskId } = useParams()
  const [searchParams] = useSearchParams()
  const tenantId = searchParams.get("tenantId") ?? ""
  const { data: task, isPending, error, refetch } = useTask(tenantId, taskId)

  if (!tenantId) return <p>테넌트 정보가 없습니다. 작업 목록에서 다시 접근해 주세요.</p>
  if (isPending) return <p>작업 정보를 불러오는 중입니다...</p>
  if (error) {
    return (
      <section>
        <p>작업 정보를 불러오지 못했습니다.</p>
        <button type="button" onClick={() => refetch()}>다시 시도</button>
      </section>
    )
  }
  if (!task) return <p>작업을 찾을 수 없습니다.</p>

  return <TaskDetailEditor key={`${task.id}-${task.version}`} task={task} tenantId={tenantId} taskId={taskId} />
}

function TaskDetailEditor({ task, tenantId, taskId }) {
  const [title, setTitle] = useState(task.title ?? "")
  const [content, setContent] = useState(task.content ?? "")
  const [dueAt, setDueAt] = useState(task.dueAt?.slice(0, 16) ?? "")
  const [branchIds, setBranchIds] = useState("")

  const updateTask = useUpdateTask(tenantId, taskId)
  const publishTask = usePublishTask(tenantId, taskId)
  const cancelTask = useCancelTask(tenantId, taskId)

  const isDraft = task.status === "DRAFT"

  async function handleUpdate(event) {
    event.preventDefault()
    await updateTask.mutateAsync({
      version: task.version,
      title,
      content,
      dueAt: dueAt.length === 16 ? `${dueAt}:00` : dueAt,
    })
  }

  async function handlePublish() {
    const ids = branchIds.split(",").map((value) => value.trim()).filter(Boolean)
    if (ids.length === 0 || ids.some((id) => !/^[1-9]\d*$/.test(id))) {
      window.alert("게시할 지점 ID를 쉼표로 구분해 입력해 주세요.")
      return
    }
    await publishTask.mutateAsync({ version: task.version, branchIds: ids })
  }

  async function handleCancel() {
    if (!window.confirm("이 작업을 취소하시겠습니까?")) return
    await cancelTask.mutateAsync({ version: task.version })
  }

  return (
    <main className="mx-auto w-full max-w-3xl space-y-6 p-6">
      <div className="flex items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold">작업 상세</h1>
          <p className="text-sm text-muted-foreground">작업 ID: {task.id}</p>
        </div>
        <Link className="underline" to={`/tasks?tenantId=${tenantId}`}>목록으로</Link>
      </div>

      <p>상태: {task.status}</p>

      <form onSubmit={handleUpdate} className="space-y-4">
        <label className="block space-y-1">
          <span>제목</span>
          <input className="w-full rounded-md border p-2" value={title}
            onChange={(event) => setTitle(event.target.value)}
            maxLength={200} required disabled={!isDraft} />
        </label>

        <label className="block space-y-1">
          <span>내용</span>
          <textarea className="w-full rounded-md border p-2" value={content}
            onChange={(event) => setContent(event.target.value)}
            maxLength={10000} rows={6} disabled={!isDraft} />
        </label>

        <label className="block space-y-1">
          <span>마감 일시</span>
          <input className="w-full rounded-md border p-2" type="datetime-local"
            value={dueAt} onChange={(event) => setDueAt(event.target.value)}
            required disabled={!isDraft} />
        </label>

        {isDraft && (
          <button className="rounded-md bg-primary px-4 py-2 text-primary-foreground"
            type="submit" disabled={updateTask.isPending}>
            {updateTask.isPending ? "저장 중..." : "수정 저장"}
          </button>
        )}
        {updateTask.error && <p role="alert">수정에 실패했습니다.</p>}
      </form>

      {isDraft && (
        <section className="space-y-3 border-t pt-4">
          <h2 className="font-semibold">작업 게시</h2>
          <label className="block space-y-1">
            <span>게시할 지점 ID (쉼표로 구분)</span>
            <input className="w-full rounded-md border p-2" value={branchIds}
              onChange={(event) => setBranchIds(event.target.value)}
              placeholder="예: 1, 2, 3" />
          </label>
          <button type="button" onClick={handlePublish} disabled={publishTask.isPending}
            className="rounded-md bg-primary px-4 py-2 text-primary-foreground">
            {publishTask.isPending ? "게시 중..." : "게시"}
          </button>
          {publishTask.error && <p role="alert">게시하지 못했습니다. 지점 ID와 작업 상태를 확인해 주세요.</p>}
        </section>
      )}

      {task.status === "PUBLISHED" && (
        <section className="border-t pt-4">
          <button type="button" onClick={handleCancel} disabled={cancelTask.isPending}
            className="rounded-md border px-4 py-2">
            {cancelTask.isPending ? "취소 중..." : "작업 취소"}
          </button>
          {cancelTask.error && <p role="alert">작업 취소에 실패했습니다.</p>}
        </section>
      )}
    </main>
  )
}
