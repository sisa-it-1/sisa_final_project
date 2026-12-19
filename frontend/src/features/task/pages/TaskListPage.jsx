import { useState } from "react"
import { Link, useOutletContext } from "react-router"
import { Plus } from "lucide-react"
import { PageHeader } from "@/components/layout/PageHeader"
import { EmptyState } from "@/components/common/EmptyState"
import { Button } from "@/components/ui/button"
import { useTasks } from "../hooks/useTaskQueries"
import { TaskPagination } from "../components/TaskPagination"
import { TaskQueryState } from "../components/TaskQueryState"
import { INITIAL_TASK_LIST, selectTaskStatus, taskListParams, taskPageNavigation } from "../lib/taskListState.js"
import { taskQueryScope } from "../lib/taskQueryScope.js"

export default function TaskListPage() {
  const context = useOutletContext()
  return <TaskListSession key={JSON.stringify([context?.userId, context?.tenantId])} context={context} />
}

function TaskListSession({ context }) {
  const { ready } = taskQueryScope(context)
  const [list, setList] = useState(INITIAL_TASK_LIST)
  const tasksQuery = useTasks(context, taskListParams(list))
  const visible = ready && tasksQuery.isSuccess && !tasksQuery.isFetching && !tasksQuery.isError
  const navigation = visible ? taskPageNavigation(tasksQuery.data, list.page) : null
  const showItems = navigation && !navigation.outOfRange

  return (
    <div className="space-y-6">
      <PageHeader
        title="작업 관리"
        description="테넌트의 작업을 조회하고 관리합니다."
        actions={
          <Button asChild>
            <Link to="/tasks/new">
              <Plus className="size-4" /> 작업 생성
            </Link>
          </Button>
        }
      />

      <div className="flex flex-wrap gap-3">
        <select
          aria-label="작업 상태"
          className="h-10 rounded-md border bg-background px-3 text-sm"
          value={list.status}
          onChange={event => setList(current => selectTaskStatus(current, event.target.value))}
        >
          <option value="">전체 상태</option>
          <option value="DRAFT">임시저장</option>
          <option value="PUBLISHED">발행</option>
          <option value="CANCELLED">취소</option>
        </select>
      </div>

      {!ready && <EmptyState title="테넌트 정보가 없습니다." />}
      {ready && <TaskQueryState query={tasksQuery} pageMismatch={visible && navigation === null} />}

      {showItems && tasksQuery.data.items.length === 0 && <EmptyState title="작업이 없습니다." />}

      {showItems && tasksQuery.data.items.length > 0 && (
          <div className="overflow-hidden rounded-xl border bg-card">
            <ul className="divide-y">
              {tasksQuery.data.items.map(task => (
                <li key={task.id} className="p-4">
                  <Link
                    to={`/tasks/${task.id}`}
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
      {navigation && <TaskPagination navigation={navigation} disabled={tasksQuery.isFetching}
        onPage={page => setList(current => ({ ...current, page }))} />}
      <Link className="underline" to="/assignments">할당 업무 목록</Link>
    </div>
  )
}
