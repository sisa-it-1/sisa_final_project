import { useState } from "react"
import { useTranslation } from "react-i18next"
import { formatDateTime } from "@/lib/formatDateTime.js"
import { Link, useOutletContext } from "react-router"
import { useAssignments } from "../hooks/useAssignmentQueries"
import { TaskPagination } from "../components/TaskPagination"
import { TaskQueryState } from "../components/TaskQueryState"
import { INITIAL_TASK_LIST, selectTaskStatus, taskListParams, taskPageNavigation } from "../lib/taskListState.js"
import { ASSIGNMENT_STATUSES } from "../lib/taskApiContract.js"
import { taskQueryScope } from "../lib/taskQueryScope.js"
import { useBranchNames } from "../hooks/useBranchNames.js"
import { Building2, CalendarClock } from "lucide-react"
import { Button } from "@/components/ui/button"
import { EmptyState } from "@/components/common/EmptyState"
import { DeadlineBadge, StatusBadge } from "@/components/common/StatusBadge"
import { assignmentDeadline, sortAssignmentsForPage } from "@/lib/workStatus.js"
import { cn } from "@/lib/utils"

export default function AssignmentListPage() {
  const context = useOutletContext()
  return <AssignmentListSession key={JSON.stringify([context?.userId, context?.tenantId])} context={context} />
}

function AssignmentListSession({ context }) {
  const { t, i18n } = useTranslation()
  const { ready } = taskQueryScope(context)
  const [list, setList] = useState(INITIAL_TASK_LIST)
  const assignmentsQuery = useAssignments(context, taskListParams(list))
  const visible = ready && assignmentsQuery.isSuccess && !assignmentsQuery.isFetching && !assignmentsQuery.isError
  const navigation = visible ? taskPageNavigation(assignmentsQuery.data, list.page) : null
  const showItems = navigation && !navigation.outOfRange

  const items = showItems ? sortAssignmentsForPage(assignmentsQuery.data?.items) : []
  const branchName = useBranchNames(context)
  // 期限間近は一覧の取得時刻で判定する（サーバーの overdue も取得時点の判定）
  const now = assignmentsQuery.dataUpdatedAt || 0
  const clearFilter = () => setList(current => selectTaskStatus(current, ""))

  return (
    <main className="mx-auto w-full max-w-5xl space-y-6 p-4 sm:p-6">
      <header>
        <h1 className="text-2xl font-bold">{t("task.assignmentMenu")}</h1>
        <p className="text-sm text-muted-foreground">{t("task.assignment.listDescription")}</p>
      </header>

      <div className="flex flex-wrap items-end gap-3">
        <label className="space-y-1">
          <span className="block text-sm font-medium">{t("task.statusLabel")}</span>
          <select className="h-10 rounded-md border bg-background px-3 text-sm" value={list.status}
            onChange={event => setList(current => selectTaskStatus(current, event.target.value))}>
            <option value="">{t("task.allStatuses")}</option>
            {ASSIGNMENT_STATUSES.map(status => (
              <option key={status} value={status}>{t(`reportFlow.assignmentStatus.${status}`)}</option>
            ))}
          </select>
        </label>
        {list.status && (
          <Button type="button" variant="outline" onClick={clearFilter}>{t("task.assignment.clearFilter")}</Button>
        )}
        {navigation && (
          <p role="status" className="pb-2 text-sm font-medium">
            {list.status && (
              <span className="mr-2 text-muted-foreground">
                {t("task.assignment.filteredBy", { status: t(`reportFlow.assignmentStatus.${list.status}`) })}
              </span>
            )}
            {t("task.pagination.count", { count: navigation.totalElements })}
          </p>
        )}
      </div>

      {!ready && <p>{t("task.noCompany")}</p>}
      {ready && <TaskQueryState query={assignmentsQuery} pageMismatch={visible && navigation === null} />}

      {showItems && items.length === 0 && (
        <div className="rounded-lg border">
          <EmptyState title={t(list.status ? "task.assignment.emptyFiltered" : "task.assignment.empty")}
            action={list.status ? <Button type="button" variant="outline" onClick={clearFilter}>
              {t("task.assignment.clearFilter")}</Button> : undefined} />
        </div>
      )}

      {showItems && items.length > 0 && (
        <section className="space-y-3">
          {items.length > 1 && <p className="text-xs text-muted-foreground">{t("task.assignment.sortNote")}</p>}
          <ul className="space-y-3">
            {items.map(assignment => {
              const deadline = assignmentDeadline(assignment, now)
              const dueText = formatDateTime(assignment.dueAt, i18n.resolvedLanguage) ?? t("reportFlow.assignment.noDueAt")
              return (
                <li key={assignment.id}>
                  <article className={cn("rounded-lg border bg-card p-4",
                    deadline === "overdue" && "border-red-300", assignment.status === "APPROVED" && "bg-muted/40")}>
                    <div className="flex flex-wrap items-start justify-between gap-3">
                      <div className="min-w-0 flex-1 space-y-2">
                        <div className="flex flex-wrap items-center gap-2">
                          <StatusBadge domain="assignment" status={assignment.status} />
                          <DeadlineBadge state={deadline} />
                        </div>
                        <h2 className="text-lg font-semibold wrap-anywhere">
                          <Link className="hover:underline" to={`/assignments/${assignment.id}`}>{assignment.title}</Link>
                        </h2>
                        <dl className="flex flex-wrap gap-x-5 gap-y-1 text-sm text-muted-foreground">
                          <div className="flex items-center gap-1.5">
                            <dt><Building2 aria-hidden="true" className="size-4" />
                              <span className="sr-only">{t("task.assignment.branch")}</span></dt>
                            <dd className="wrap-anywhere">{branchName(assignment.branchId)
                              ?? t("task.assignment.branchFallback", { id: assignment.branchId })}</dd>
                          </div>
                          <div className={cn("flex items-center gap-1.5", deadline === "overdue" && "font-medium text-red-700",
                            deadline === "dueSoon" && "font-medium text-amber-900")}>
                            <dt><CalendarClock aria-hidden="true" className="size-4" />
                              <span className="sr-only">{t("reportFlow.assignment.dueAt")}</span></dt>
                            <dd>{dueText}</dd>
                          </div>
                        </dl>
                      </div>
                      <Button asChild variant="outline" className="shrink-0">
                        <Link to={`/assignments/${assignment.id}`}>{t("task.assignment.viewDetail")}</Link>
                      </Button>
                    </div>
                  </article>
                </li>
              )
            })}
          </ul>
        </section>
      )}

      {navigation && <TaskPagination navigation={navigation} disabled={assignmentsQuery.isFetching}
        onPage={page => setList(current => ({ ...current, page }))} />}
      <nav className="flex gap-3 border-t pt-4">
        <Link className="underline" to="/tasks">{t("task.list")}</Link>
      </nav>
    </main>
  )
}
