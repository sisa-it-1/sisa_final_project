import { useState } from "react"
import { Link, useSearchParams } from "react-router"
import { useQuery } from "@tanstack/react-query"
import { protectedApi } from "@/api/protectedApi"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { useAssignments } from "../hooks/useAssignmentQueries"

export default function AssignmentListPage() {
  const [searchParams, setSearchParams] = useSearchParams()
  const { user } = useAuth()
  const tenantId = searchParams.get("tenantId") ?? ""
  const [status, setStatus] = useState("")

  const tenantsQuery = useQuery({
    queryKey: ["organization", "myTenants", user?.userId ?? null],
    enabled: Boolean(user?.userId),
    retry: false,
    queryFn: async ({ signal }) => {
      const result = await protectedApi.get("/tenants/me", { signal })
      return result.items ?? []
    },
  })

  const assignmentsQuery = useAssignments(tenantId, {
    page: 0,
    size: 20,
    ...(status ? { status } : {}),
  })

  function selectTenant(value) {
    setSearchParams(value ? { tenantId: value } : {})
  }

  return (
    <main className="mx-auto w-full max-w-5xl space-y-6 p-6">
      <header>
        <h1 className="text-2xl font-bold">할당 업무</h1>
        <p className="text-sm text-muted-foreground">지점에 할당된 업무를 조회합니다.</p>
      </header>

      <div className="flex flex-wrap gap-3">
        <label className="space-y-1">
          <span className="block text-sm">테넌트</span>
          <select className="rounded-md border p-2" value={tenantId}
            onChange={(event) => selectTenant(event.target.value)}>
            <option value="">테넌트를 선택하세요</option>
            {(tenantsQuery.data ?? []).map((tenant) => (
              <option key={tenant.tenantId} value={tenant.tenantId}>
                {tenant.name}
              </option>
            ))}
          </select>
        </label>

        <label className="space-y-1">
          <span className="block text-sm">상태</span>
          <select className="rounded-md border p-2" value={status}
            onChange={(event) => setStatus(event.target.value)}>
            <option value="">전체</option>
            <option value="PENDING">대기</option>
            <option value="IN_PROGRESS">진행 중</option>
            <option value="COMPLETED">완료</option>
            <option value="CANCELLED">취소</option>
          </select>
        </label>
      </div>

      {tenantsQuery.isPending && <p>테넌트 정보를 불러오는 중입니다...</p>}
      {tenantsQuery.error && <p role="alert">테넌트 정보를 불러오지 못했습니다.</p>}
      {assignmentsQuery.isPending && <p>할당 업무를 불러오는 중입니다...</p>}
      {assignmentsQuery.error && <p role="alert">할당 업무 조회에 실패했습니다.</p>}

      {!tenantId && <p>먼저 테넌트를 선택해 주세요.</p>}

      {tenantId && !assignmentsQuery.isPending && !assignmentsQuery.error && (
        <section className="space-y-3">
          {(assignmentsQuery.data ?? []).length === 0 ? (
            <p className="rounded-lg border p-6 text-center">할당된 업무가 없습니다.</p>
          ) : (
            assignmentsQuery.data.map((assignment) => (
              <article key={assignment.id} className="rounded-lg border p-4">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h2 className="font-semibold">{assignment.title}</h2>
                    <p className="text-sm text-muted-foreground">
                      지점 ID: {assignment.branchId} · 상태: {assignment.status}
                    </p>
                    <p className="text-sm">
                      마감: {assignment.dueAt ?? "미정"}
                      {assignment.overdue && <span className="ml-2 text-red-600">기한 초과</span>}
                    </p>
                  </div>
                  <Link className="rounded-md border px-3 py-2 underline"
                    to={`/assignments/${assignment.id}?tenantId=${tenantId}`}>
                    상세 보기
                  </Link>
                </div>
              </article>
            ))
          )}
        </section>
      )}

      <nav className="flex gap-3 border-t pt-4">
        <Link className="underline" to="/tasks">작업 목록</Link>
      </nav>
    </main>
  )
}
