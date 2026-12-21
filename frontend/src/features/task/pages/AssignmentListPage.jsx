import { useTranslation } from "react-i18next"
import { formatDateTime } from "@/lib/formatDateTime.js"
import { Link, useOutletContext } from "react-router"
import { useAssignments } from "../hooks/useAssignmentQueries"
import { useAssignmentListState } from "../hooks/useAssignmentListState.js"
import { TaskPagination } from "../components/TaskPagination"
import { TaskQueryState } from "../components/TaskQueryState"
import { selectTaskBranch, selectTaskStatus, taskListParams, taskPageNavigation } from "../lib/taskListState.js"
import { ASSIGNMENT_STATUSES } from "../lib/taskApiContract.js"
import { taskQueryScope } from "../lib/taskQueryScope.js"
import { useBranchNames } from "../hooks/useBranchNames.js"
import { Building2, CalendarClock, X } from "lucide-react"
import { Button } from "@/components/ui/button"
import { EmptyState } from "@/components/common/EmptyState"
import { DeadlineBadge, StatusBadge } from "@/components/common/StatusBadge"
import { assignmentDeadline, sortAssignmentsForPage } from "@/lib/workStatus.js"
import { cn } from "@/lib/utils"
import { nativeSelectClassName } from "@/components/ui/nativeSelect"

export default function AssignmentListPage() {
  const context = useOutletContext()
  return <AssignmentListSession key={JSON.stringify([context?.userId, context?.tenantId])} context={context} />
}

function AssignmentListSession({ context }) {
  const { t, i18n } = useTranslation()
  const { ready } = taskQueryScope(context)
  // 店舗・ステータスの絞り込みは URL（ダッシュボードからの遷移・再読み込み・戻る/進む）、ページは画面内で保持する
  const { list, setList, invalidFilters, resetFilters } = useAssignmentListState()
  const invalidFilter = invalidFilters.length > 0
  // 不正な URL 条件は全件表示に広げず、リクエストもしない（会社の文脈を渡さないとクエリは無効のまま）
  const assignmentsQuery = useAssignments(invalidFilter ? null : context, taskListParams(list))
  const visible = ready && assignmentsQuery.isSuccess && !assignmentsQuery.isFetching && !assignmentsQuery.isError
  const navigation = visible ? taskPageNavigation(assignmentsQuery.data, list.page) : null
  const showItems = navigation && !navigation.outOfRange

  const items = showItems ? sortAssignmentsForPage(assignmentsQuery.data?.items) : []
  const branchName = useBranchNames(context)
  const filtered = Boolean(list.status || list.branchId)
  const selectedBranchName = list.branchId ? branchName(list.branchId) : null
  // 期限間近は一覧の取得時刻で判定する（サーバーの overdue も取得時点の判定）
  const now = assignmentsQuery.dataUpdatedAt || 0
  // 「絞り込みを解除」は店舗・ステータスの両方を解除する
  const clearFilter = () => setList(current => selectTaskStatus(selectTaskBranch(current, ""), ""))
  const clearBranch = () => setList(current => selectTaskBranch(current, ""))

  return (
    <div className="mx-auto w-full max-w-5xl space-y-6">
      <header>
        <h1 className="text-2xl font-bold">{t("task.assignmentMenu")}</h1>
        <p className="text-sm text-muted-foreground">{t("task.assignment.listDescription")}</p>
      </header>

      <div className="flex flex-wrap items-end gap-3">
        <label className="w-full space-y-1 sm:w-auto">
          <span className="block text-sm font-medium">{t("task.statusLabel")}</span>
          <select className={`${nativeSelectClassName} sm:w-auto`} value={list.status} disabled={invalidFilter}
            onChange={event => setList(current => selectTaskStatus(current, event.target.value))}>
            <option value="">{t("task.allStatuses")}</option>
            {ASSIGNMENT_STATUSES.map(status => (
              <option key={status} value={status}>{t(`reportFlow.assignmentStatus.${status}`)}</option>
            ))}
          </select>
        </label>
        {list.branchId && !invalidFilter && (
          <div className="flex min-w-0 max-w-full items-center gap-1 rounded-md border bg-muted/40 py-1 pr-1 pl-3 text-sm">
            <Building2 aria-hidden="true" className="size-4 shrink-0 text-muted-foreground" />
            <span className="min-w-0 wrap-anywhere">
              {t("task.assignment.branchFilter", {
                branch: selectedBranchName ?? t("task.assignment.branchFallback", { id: list.branchId }),
              })}
            </span>
            <Button type="button" variant="ghost" size="sm" onClick={clearBranch}>
              <X aria-hidden="true" className="size-4" />
              {t("task.assignment.clearBranchFilter")}
            </Button>
          </div>
        )}
        {filtered && !invalidFilter && (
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
      {ready && invalidFilter && (
        <div role="alert" className="rounded-lg border border-destructive/40">
          <EmptyState title={t("task.assignment.invalidFilterTitle")}
            description={t("task.assignment.invalidFilterDescription")}
            action={<Button type="button" variant="outline" onClick={resetFilters}>{t("task.assignment.showAll")}</Button>} />
        </div>
      )}
      {ready && !invalidFilter && (
        <TaskQueryState query={assignmentsQuery} pageMismatch={visible && navigation === null} />
      )}

      {showItems && items.length === 0 && (
        <div className="rounded-lg border">
          <EmptyState title={t(filtered ? "task.assignment.emptyFiltered" : "task.assignment.empty")}
            action={filtered ? <Button type="button" variant="outline" onClick={clearFilter}>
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
                    <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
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
                      <Button asChild variant="outline" className="self-start">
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
    </div>
  )
}
