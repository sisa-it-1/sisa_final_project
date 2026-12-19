import { useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { Link } from "react-router"
import { Plus, ClipboardList } from "lucide-react"
import { protectedApi } from "@/api/protectedApi"
import { PageHeader } from "@/components/layout/PageHeader"
import { LoadingState } from "@/components/common/LoadingState"
import { ErrorState } from "@/components/common/ErrorState"
import { EmptyState } from "@/components/common/EmptyState"
import { Button } from "@/components/ui/button"
import { useTasks } from "../hooks/useTaskQueries"

export default function TaskListPage() {
  const [tenantId, setTenantId] = useState("")
  const [status, setStatus] = useState("")

  const tenantsQuery = useQuery({
    queryKey: ["organization", "myTenants"],
    queryFn: async () => {
      const result = await protectedApi.get("/tenants/me")
      return result.items ?? []
    },
  })

  const tasksQuery = useTasks(tenantId, status)

  return (
    <div className="space-y-6">
      <PageHeader
        title="작업 관리"
        description="테넌트의 작업을 조회하고 관리합니다."
        actions={
          <Button asChild>
            <Link to={`/tasks/new${tenantId ? `?tenantId=${tenantId}` : ""}`}>
              <Plus className="size-4" /> 작업 생성
            </Link>
          </Button>
        }
      />

      <div className="flex flex-wrap gap-3">
        <select
          aria-label="테넌트 선택"
          className="h-10 rounded-md border bg-background px-3 text-sm"
          value={tenantId}
          onChange={event => setTenantId(event.target.value)}
        >
          <option value="">테넌트를 선택하세요</option>
          {(tenantsQuery.data ?? []).map(tenant => (
            <option key={tenant.tenantId} value={tenant.tenantId}>
              {tenant.name}
            </option>
          ))}
        </select>

        <select
          aria-label="작업 상태"
          className="h-10 rounded-md border bg-background px-3 text-sm"
          value={status}
          onChange={event => setStatus(event.target.value)}
        >
          <option value="">전체 상태</option>
          <option value="DRAFT">임시저장</option>
          <option value="PUBLISHED">발행</option>
          <option value="CANCELLED">취소</option>
        </select>
      </div>

      {tenantsQuery.isPending && <LoadingState />}
      {tenantsQuery.isError && <ErrorState onRetry={tenantsQuery.refetch} />}

      {!tenantsQuery.isPending && tenantsQuery.data?.length === 0 && (
        <EmptyState title="소속된 테넌트가 없습니다." />
      )}

      {tenantId && tasksQuery.isPending && <LoadingState />}
      {tenantId && tasksQuery.isError && (
        <ErrorState onRetry={tasksQuery.refetch} />
      )}

      {tenantId && !tasksQuery.isPending && !tasksQuery.isError &&
        tasksQuery.data?.length === 0 && <EmptyState title="작업이 없습니다." />}

      {tenantId && !tasksQuery.isPending && !tasksQuery.isError &&
        tasksQuery.data?.length > 0 && (
          <div className="overflow-hidden rounded-xl border bg-card">
            <ul className="divide-y">
              {tasksQuery.data.map(task => (
                <li key={task.id} className="p-4">
                  <Link
                    to={`/tasks/${task.id}?tenantId=${tenantId}`}
                    className="flex items-center justify-between gap-4 hover:underline"
                  >
                    <div className="min-w-0">
                      <p className="font-semibold wrap-anywhere">{task.title}</p>
                      <p className="mt-1 text-sm text-muted-foreground">
                        마감: {task.dueAt ? new Date(task.dueAt).toLocaleString() : "-"}
                      </p>
                    </div>
                    <span className="shrink-0 rounded-full bg-muted px-3 py-1 text-xs">
                      {task.status}
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
          </div>
        )}
      {!tenantId && !tenantsQuery.isPending && tenantsQuery.data?.length > 0 && (
        <div className="rounded-xl border p-8 text-center text-muted-foreground">
          <ClipboardList className="mx-auto mb-3 size-8" />
          테넌트를 선택하면 작업 목록을 확인할 수 있습니다.
        </div>
      )}
    </div>
  )
}
