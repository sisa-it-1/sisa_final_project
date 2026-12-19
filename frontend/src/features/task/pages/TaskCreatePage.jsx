import { useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { useNavigate, useSearchParams } from "react-router"
import { protectedApi } from "@/api/protectedApi"
import { PageHeader } from "@/components/layout/PageHeader"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import { useCreateTask } from "../hooks/useTaskQueries"

export default function TaskCreatePage() {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const initialTenantId = params.get("tenantId") ?? ""
  const [tenantId, setTenantId] = useState(initialTenantId)
  const [title, setTitle] = useState("")
  const [content, setContent] = useState("")
  const [dueAt, setDueAt] = useState("")
  const [errorMessage, setErrorMessage] = useState("")

  const tenantsQuery = useQuery({
    queryKey: ["organization", "myTenants"],
    queryFn: async () => {
      const result = await protectedApi.get("/tenants/me")
      return result.items ?? []
    },
  })

  const createMutation = useCreateTask(tenantId)

  async function handleSubmit(event) {
    event.preventDefault()
    setErrorMessage("")

    if (!tenantId || !title.trim() || !dueAt) {
      setErrorMessage("테넌트, 작업 제목, 마감일을 입력해 주세요.")
      return
    }

    try {
      const result = await createMutation.mutateAsync({
        title: title.trim(),
        content,
        dueAt: dueAt.length === 16 ? `${dueAt}:00` : dueAt,
      })
      navigate(`/tasks/${result.id}?tenantId=${tenantId}`)
    } catch {
      setErrorMessage("작업 생성에 실패했습니다. 입력값과 권한을 확인해 주세요.")
    }
  }

  return (
    <div className="mx-auto max-w-2xl space-y-6">
      <PageHeader title="작업 생성" description="새로운 작업을 등록합니다." />

      <form onSubmit={handleSubmit} className="space-y-5 rounded-xl border bg-card p-5">
        <div className="space-y-2">
          <label htmlFor="task-tenant" className="text-sm font-medium">테넌트</label>
          <select
            id="task-tenant"
            required
            value={tenantId}
            onChange={event => setTenantId(event.target.value)}
            className="h-10 w-full rounded-md border bg-background px-3"
          >
            <option value="">테넌트를 선택하세요</option>
            {(tenantsQuery.data ?? []).map(tenant => (
              <option key={tenant.tenantId} value={tenant.tenantId}>
                {tenant.name}
              </option>
            ))}
          </select>
        </div>

        <div className="space-y-2">
          <label htmlFor="task-title" className="text-sm font-medium">작업 제목</label>
          <Input
            id="task-title"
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
            type="datetime-local"
            value={dueAt}
            onChange={event => setDueAt(event.target.value)}
            required
          />
        </div>

        {errorMessage && (
          <p role="alert" className="text-sm text-destructive">{errorMessage}</p>
        )}

        <div className="flex justify-end gap-2">
          <Button type="button" variant="outline" onClick={() => navigate("/tasks")}>
            취소
          </Button>
          <Button type="submit" disabled={createMutation.isPending}>
            {createMutation.isPending ? "저장 중..." : "작업 생성"}
          </Button>
        </div>
      </form>
    </div>
  )
}
