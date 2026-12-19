import { useEffect, useRef, useState } from "react"
import { Link, useOutletContext } from "react-router"
import { useTranslation } from "react-i18next"
import { EmptyState } from "@/components/common/EmptyState"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { Button } from "@/components/ui/button"
import { NotificationItem } from "../components/NotificationItem.jsx"
import { useNotificationReadFlow, useNotifications } from "../hooks/useNotificationQueries.js"
import { canRetryNotificationRead, getNotificationErrorKey, isNotificationAccessRevoked } from "../lib/notificationErrors.js"
import {
  INITIAL_NOTIFICATION_LIST,
  notificationControls,
  notificationListParams,
  notificationPageNavigation,
  selectNotificationFilter,
} from "../lib/notificationListState.js"
import { notificationQueryScope } from "../lib/notificationQueryScope.js"

export default function NotificationListPage() {
  const context = useOutletContext()
  // A user or company change rebuilds the whole screen, its state and its pending flow.
  return <NotificationListSession key={JSON.stringify([context?.userId, context?.tenantId])} context={context} />
}

function NotificationListSession({ context }) {
  const { t } = useTranslation()
  const { ready } = notificationQueryScope(context)
  const [list, setList] = useState(INITIAL_NOTIFICATION_LIST)
  const { flow, state, markRead, discardCache } = useNotificationReadFlow(context)
  const query = useNotifications(context, notificationListParams(list), { blocked: state.denied })
  const discarded = useRef(false)

  // 401/403 from the list GET revokes the screen for good (until the company is re-selected).
  const revokedByQuery = isNotificationAccessRevoked(query.error)
  useEffect(() => {
    if (revokedByQuery) flow.revoke()
  }, [revokedByQuery, flow])
  const denied = state.denied || revokedByQuery
  useEffect(() => {
    if (denied && !discarded.current) {
      discarded.current = true
      discardCache()
    }
  }, [denied, discardCache])

  // Same-scope cached data stays visible after a failed refetch so the locked item can offer its reload action.
  const navigation = !denied && query.data ? notificationPageNavigation(query.data, list.page) : null
  const showItems = navigation && !navigation.outOfRange
  const recovery = navigation?.outOfRange && !query.isFetching ? navigation.recovery : null
  // Moves to the last valid page once (state adjustment during render, no effect). The target
  // page is never out of range again, so this cannot loop.
  if (recovery !== null && list.page !== recovery) setList({ ...list, page: recovery })

  const refetch = options => query.refetch(options)
  const controls = notificationControls(state, query.isFetching)
  const unreadFilter = list.filter === "unread"

  if (denied) {
    return (
      <div className="space-y-6">
        <PageHeader title={t("notification.title")} />
        <EmptyState title={t("notification.access.revokedTitle")}
          description={t("notification.access.revokedDescription")}
          action={<Button asChild><Link to="/tenants/select">{t("notification.access.selectTenant")}</Link></Button>} />
      </div>
    )
  }

  return (
    <div className="max-w-3xl space-y-6">
      <PageHeader title={t("notification.title")} description={t("notification.description")} />

      <div role="group" aria-label={t("notification.filter.label")} className="flex flex-wrap gap-2">
        {["all", "unread"].map(filter => (
          <Button key={filter} type="button" variant={list.filter === filter ? "default" : "outline"}
            aria-pressed={list.filter === filter} disabled={controls.filterDisabled}
            onClick={() => setList(current => selectNotificationFilter(current, filter))}>
            {t(`notification.filter.${filter}`)}
          </Button>
        ))}
      </div>

      {/* Page-level so the way out of an unresolved write never depends on what is visible. */}
      {controls.reload && (
        <div className="grid justify-items-start gap-2 rounded-lg border border-destructive/40 p-4">
          <p role="alert" className="text-sm text-destructive">{t(`notification.feedback.${controls.reload.reason}`)}</p>
          <Button type="button" variant="outline" onClick={() => flow.reload(refetch)}>
            {t("notification.actions.reload")}
          </Button>
        </div>
      )}
      {controls.reconciling && state.phase === "reloading" && (
        <p role="status" className="text-sm text-muted-foreground">{t("notification.feedback.reloading")}</p>
      )}

      {state.notice && (
        <p role="status" className="text-sm text-muted-foreground">{t(`notification.feedback.${state.notice}`)}</p>
      )}

      {ready && (query.isPending || (query.isFetching && !showItems)) && <LoadingState />}
      {ready && query.isError && !query.isFetching && (
        <ErrorState message={t(getNotificationErrorKey(query.error))}
          onRetry={state.phase === "idle" && canRetryNotificationRead(query.error) ? () => query.refetch({ cancelRefetch: false }) : undefined} />
      )}
      {ready && query.data && !query.isFetching && navigation === null && !query.isError && (
        <ErrorState message={t("notification.errors.pageMismatch")}
          onRetry={() => query.refetch({ cancelRefetch: false })} />
      )}

      {showItems && (query.data.items.length === 0 ? (
        <EmptyState title={t(unreadFilter ? "notification.empty.unreadTitle" : "notification.empty.allTitle")}
          description={t(unreadFilter ? "notification.empty.unreadDescription" : "notification.empty.allDescription")} />
      ) : (
        <ul aria-label={t("notification.list.label")} className="grid gap-3">
          {query.data.items.map(item => (
            <NotificationItem key={item.id} item={item} flow={state} busy={controls.markReadDisabled}
              onMarkRead={id => markRead(id, refetch)} />
          ))}
        </ul>
      ))}

      {navigation && (
        <nav className="flex flex-wrap items-center gap-3" aria-label={t("notification.pagination.label")}>
          <span className="text-sm text-muted-foreground">
            {t("notification.pagination.count", { count: navigation.totalElements })}
          </span>
          {navigation.outOfRange ? (
            <>
              <span role="status">{t("notification.pagination.outOfRange")}</span>
              <Button type="button" variant="outline" disabled={query.isFetching}
                onClick={() => setList(current => ({ ...current, page: navigation.recovery }))}>
                {t("notification.pagination.recover")}
              </Button>
            </>
          ) : navigation.totalPages > 1 ? (
            <>
              <Button type="button" variant="outline" disabled={controls.pagingDisabled || navigation.previous === null}
                onClick={() => setList(current => ({ ...current, page: navigation.previous }))}>
                {t("organization.pagination.previous")}
              </Button>
              <span role="status">
                {t("organization.pagination.position", { page: navigation.displayPage, total: navigation.totalPages })}
              </span>
              <Button type="button" variant="outline" disabled={controls.pagingDisabled || navigation.next === null}
                onClick={() => setList(current => ({ ...current, page: navigation.next }))}>
                {t("organization.pagination.next")}
              </Button>
            </>
          ) : null}
        </nav>
      )}
    </div>
  )
}
