import { useState } from "react"
import { Link, useOutletContext } from "react-router"
import { useAssignments } from "../hooks/useAssignmentQueries"
import { TaskPagination } from "../components/TaskPagination"
import { TaskQueryState } from "../components/TaskQueryState"
import { INITIAL_TASK_LIST, selectTaskStatus, taskListParams, taskPageNavigation } from "../lib/taskListState.js"
import { taskQueryScope } from "../lib/taskQueryScope.js"

export default function AssignmentListPage() {
  const context = useOutletContext()
  return <AssignmentListSession key={JSON.stringify([context?.userId, context?.tenantId])} context={context} />
}

function AssignmentListSession({ context }) {
  const { ready } = taskQueryScope(context)
  const [list, setList] = useState(INITIAL_TASK_LIST)
  const assignmentsQuery = useAssignments(context, taskListParams(list))
  const visible = ready && assignmentsQuery.isSuccess && !assignmentsQuery.isFetching && !assignmentsQuery.isError
  const navigation = visible ? taskPageNavigation(assignmentsQuery.data, list.page) : null
  const showItems = navigation && !navigation.outOfRange

  return (
    <main className="mx-auto w-full max-w-5xl space-y-6 p-6">
      <header>
        <h1 className="text-2xl font-bold">할당 업무</h1>
        <p className="text-sm text-muted-foreground">지점에 할당된 업무를 조회합니다.</p>
      </header>

      <div className="flex flex-wrap gap-3">
        <label className="space-y-1">
          <span className="block text-sm">상태</span>
          <select className="rounded-md border p-2" value={list.status}
            onChange={event => setList(current => selectTaskStatus(current, event.target.value))}>
            <option value="">전체</option>
            <option value="ASSIGNED">할당</option>
            <option value="IN_REVIEW">검토 중</option>
            <option value="APPROVED">승인</option>
            <option value="REJECTED">반려</option>
            <option value="CANCELLED">취소</option>
          </select>
        </label>
      </div>

      {!ready && <p>먼저 테넌트를 선택해 주세요.</p>}
      {ready && <TaskQueryState query={assignmentsQuery} pageMismatch={visible && navigation === null} />}

      {showItems && (
        <section className="space-y-3">
          {(assignmentsQuery.data?.items ?? []).length === 0 ? (
            <p className="rounded-lg border p-6 text-center">할당된 업무가 없습니다.</p>
          ) : (
            assignmentsQuery.data.items.map((assignment) => (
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
                    to={`/assignments/${assignment.id}`}>
                    상세 보기
                  </Link>
                </div>
              </article>
            ))
          )}
        </section>
      )}

      {navigation && <TaskPagination navigation={navigation} disabled={assignmentsQuery.isFetching}
        onPage={page => setList(current => ({ ...current, page }))} />}
      <nav className="flex gap-3 border-t pt-4">
        <Link className="underline" to="/tasks">작업 목록</Link>
      </nav>
    </main>
  )
}
