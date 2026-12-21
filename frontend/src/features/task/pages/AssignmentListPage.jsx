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

  return (
    <main className="mx-auto w-full max-w-5xl space-y-6 p-6">
      <header>
        <h1 className="text-2xl font-bold">{t("task.assignmentMenu")}</h1>
        <p className="text-sm text-muted-foreground">{t("task.assignment.listDescription")}</p>
      </header>

      <div className="flex flex-wrap gap-3">
        <label className="space-y-1">
          <span className="block text-sm">{t("task.statusLabel")}</span>
          <select className="rounded-md border p-2" value={list.status}
            onChange={event => setList(current => selectTaskStatus(current, event.target.value))}>
            <option value="">{t("task.allStatuses")}</option>
            {ASSIGNMENT_STATUSES.map(status => (
              <option key={status} value={status}>{t(`reportFlow.assignmentStatus.${status}`)}</option>
            ))}
          </select>
        </label>
      </div>

      {!ready && <p>{t("task.noCompany")}</p>}
      {ready && <TaskQueryState query={assignmentsQuery} pageMismatch={visible && navigation === null} />}

      {showItems && (
        <section className="space-y-3">
          {(assignmentsQuery.data?.items ?? []).length === 0 ? (
            <p className="rounded-lg border p-6 text-center">{t("task.assignment.empty")}</p>
          ) : (
            assignmentsQuery.data.items.map((assignment) => (
              <article key={assignment.id} className="rounded-lg border p-4">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h2 className="font-semibold">{assignment.title}</h2>
                    <p className="text-sm text-muted-foreground">
                      {t("reportFlow.assignment.branch")} — {assignment.branchId} · {t("task.statusLabel")} —{" "}
                      {t([`reportFlow.assignmentStatus.${assignment.status}`, "common.unknownStatus"])}
                    </p>
                    <p className="text-sm">
                      {t("reportFlow.assignment.dueAt")} —{" "}
                      {formatDateTime(assignment.dueAt, i18n.resolvedLanguage) ?? t("reportFlow.assignment.noDueAt")}
                      {assignment.overdue && <span className="ml-2 text-red-600">{t("task.assignment.overdue")}</span>}
                    </p>
                  </div>
                  <Link className="rounded-md border px-3 py-2 underline"
                    to={`/assignments/${assignment.id}`}>
                    {t("task.assignment.viewDetail")}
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
        <Link className="underline" to="/tasks">{t("task.list")}</Link>
      </nav>
    </main>
  )
}
