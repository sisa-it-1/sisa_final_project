import { useState } from "react"
import { useTranslation } from "react-i18next"
import { formatDateTime } from "@/lib/formatDateTime.js"
import { Link, useOutletContext } from "react-router"
import { Plus } from "lucide-react"
import { PageHeader } from "@/components/layout/PageHeader"
import { EmptyState } from "@/components/common/EmptyState"
import { Button } from "@/components/ui/button"
import { useTasks } from "../hooks/useTaskQueries"
import { TaskPagination } from "../components/TaskPagination"
import { TaskQueryState } from "../components/TaskQueryState"
import { INITIAL_TASK_LIST, selectTaskStatus, taskListParams, taskPageNavigation } from "../lib/taskListState.js"
import { TASK_STATUSES } from "../lib/taskApiContract.js"
import { taskQueryScope } from "../lib/taskQueryScope.js"

export default function TaskListPage() {
  const context = useOutletContext()
  return <TaskListSession key={JSON.stringify([context?.userId, context?.tenantId])} context={context} />
}

function TaskListSession({ context }) {
  const { t, i18n } = useTranslation()
  const { ready } = taskQueryScope(context)
  const [list, setList] = useState(INITIAL_TASK_LIST)
  const tasksQuery = useTasks(context, taskListParams(list))
  const visible = ready && tasksQuery.isSuccess && !tasksQuery.isFetching && !tasksQuery.isError
  const navigation = visible ? taskPageNavigation(tasksQuery.data, list.page) : null
  const showItems = navigation && !navigation.outOfRange

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("task.menu")}
        description={t("task.listDescription")}
        actions={
          <Button asChild>
            <Link to="/tasks/new">
              <Plus className="size-4" /> {t("task.create")}
            </Link>
          </Button>
        }
      />

      <div className="flex flex-wrap gap-3">
        <select
          aria-label={t("task.statusLabel")}
          className="h-10 rounded-md border bg-background px-3 text-sm"
          value={list.status}
          onChange={event => setList(current => selectTaskStatus(current, event.target.value))}
        >
          <option value="">{t("task.allStatuses")}</option>
          {TASK_STATUSES.map(status => (
            <option key={status} value={status}>{t(`task.status.${status}`)}</option>
          ))}
        </select>
      </div>

      {!ready && <EmptyState title={t("task.noCompany")} />}
      {ready && <TaskQueryState query={tasksQuery} pageMismatch={visible && navigation === null} />}

      {showItems && tasksQuery.data.items.length === 0 && <EmptyState title={t("task.empty")} />}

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
                        {t("reportFlow.assignment.dueAt")} — {formatDateTime(task.dueAt, i18n.resolvedLanguage) ?? t("reportFlow.assignment.noDueAt")}
                      </p>
                    </div>
                    <span className="shrink-0 rounded-full bg-muted px-3 py-1 text-xs">
                      {t([`task.status.${task.status}`, "common.unknownStatus"])}
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
          </div>
        )}
      {navigation && <TaskPagination navigation={navigation} disabled={tasksQuery.isFetching}
        onPage={page => setList(current => ({ ...current, page }))} />}
      <Link className="underline" to="/assignments">{t("task.assignment.list")}</Link>
    </div>
  )
}
