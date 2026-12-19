import { useEffect, useState } from "react"
import { Link, useOutletContext } from "react-router"
import { useTranslation } from "react-i18next"
import { EmptyState } from "@/components/common/EmptyState"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { Button } from "@/components/ui/button"
import { useDashboard, useDiscardDashboardCache } from "../hooks/useDashboardQuery.js"
import { DASHBOARD_STATUS_FIELDS, formatCompletionRate } from "../lib/dashboardApiContract.js"
import { canRetryDashboard, getDashboardErrorKey, isDashboardAccessRevoked } from "../lib/dashboardErrors.js"
import { dashboardQueryScope } from "../lib/dashboardQueryScope.js"

export default function DashboardPage() {
  const context = useOutletContext()
  // A user or company change rebuilds the whole screen and its state.
  return <DashboardSession key={JSON.stringify([context?.userId, context?.tenantId])} context={context} />
}

function DashboardSession({ context }) {
  const { t, i18n } = useTranslation()
  const { ready } = dashboardQueryScope(context)
  const [denied, setDenied] = useState(false)
  const query = useDashboard(context, { blocked: denied })
  const discardCache = useDiscardDashboardCache(context)

  // 401/403 (or an inactive company) revokes the screen until the company is selected again.
  // State adjustment during render: once denied, the query is disabled, so this cannot loop.
  if (!denied && isDashboardAccessRevoked(query.error)) setDenied(true)
  useEffect(() => {
    if (denied) discardCache()
  }, [denied, discardCache])

  if (denied) {
    return (
      <div className="space-y-6">
        <PageHeader title={t("dashboard.title")} />
        <EmptyState title={t("dashboard.access.revokedTitle")}
          description={t("dashboard.access.revokedDescription")}
          action={<Button asChild><Link to="/tenants/select">{t("dashboard.access.selectTenant")}</Link></Button>} />
      </div>
    )
  }

  const branches = query.data?.branches
  const refreshing = query.isFetching

  return (
    <div className="space-y-6">
      <PageHeader title={t("dashboard.title")} description={t("dashboard.description")}
        actions={ready && (
          <Button type="button" variant="outline" disabled={refreshing}
            onClick={() => query.refetch({ cancelRefetch: false })}>
            {t("dashboard.actions.refresh")}
          </Button>
        )} />

      {ready && (query.isPending || (query.isError && refreshing)) && <LoadingState />}
      {ready && query.isError && !refreshing && (
        <ErrorState message={t(getDashboardErrorKey(query.error))}
          onRetry={canRetryDashboard(query.error) ? () => query.refetch({ cancelRefetch: false }) : undefined} />
      )}

      {branches && !query.isError && (branches.length === 0 ? (
        <EmptyState title={t("dashboard.empty.title")} description={t("dashboard.empty.description")} />
      ) : (
        <>
          <p className="text-xs text-muted-foreground">{t("dashboard.completionRateHelp")}</p>
          <ul aria-label={t("dashboard.branchList.label")} aria-busy={refreshing}
            className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
            {branches.map(branch => (
              <li key={branch.branchId} className="grid gap-4 rounded-lg border bg-card p-4">
                <h2 className="font-semibold wrap-anywhere">{branch.branchName}</h2>
                <div className="grid gap-2">
                  <div className="flex items-baseline justify-between gap-2">
                    <span className="text-sm text-muted-foreground">{t("dashboard.completionRate")}</span>
                    <span className="text-2xl font-bold tabular-nums">
                      {formatCompletionRate(branch.completionRate, i18n.language)}
                    </span>
                  </div>
                  <div aria-hidden="true" className="h-2 overflow-hidden rounded-full bg-muted">
                    <div className="h-full rounded-full bg-primary" style={{ width: `${branch.completionRate}%` }} />
                  </div>
                </div>
                <dl className="grid grid-cols-2 gap-x-4 gap-y-1 text-sm">
                  <div className="col-span-2 flex justify-between gap-2 border-b pb-1 font-semibold">
                    <dt>{t("dashboard.total")}</dt>
                    <dd className="tabular-nums">{branch.totalCount}</dd>
                  </div>
                  {DASHBOARD_STATUS_FIELDS.map(field => (
                    <div key={field} className="flex justify-between gap-2">
                      <dt className="text-muted-foreground">{t(`dashboard.status.${field}`)}</dt>
                      <dd className="tabular-nums">{branch[field]}</dd>
                    </div>
                  ))}
                </dl>
              </li>
            ))}
          </ul>
        </>
      ))}
    </div>
  )
}
