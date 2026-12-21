import { useEffect, useState } from "react"
import { Link, useOutletContext } from "react-router"
import { useQuery } from "@tanstack/react-query"
import { useTranslation } from "react-i18next"
import { RefreshCw } from "lucide-react"
import { protectedApi } from "@/api/protectedApi"
import { EmptyState } from "@/components/common/EmptyState"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { Button } from "@/components/ui/button"
import { myTenantsQueryOptions } from "@/features/organization/api/myTenantsQuery"
import { reviewableBranchMode } from "@/lib/workStatus.js"
import { DashboardBranchCard, DashboardSummary } from "../components/DashboardProgress.jsx"
import { useDashboard, useDiscardDashboardCache } from "../hooks/useDashboardQuery.js"
import { canRetryDashboard, getDashboardErrorKey, isDashboardAccessRevoked } from "../lib/dashboardErrors.js"
import { dashboardBranchLinks } from "../lib/dashboardLinks.js"
import { dashboardQueryScope } from "../lib/dashboardQueryScope.js"
import { formatFetchedAt, summarizeDashboard } from "../lib/dashboardSummary.js"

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
  // The company role (GET /tenants/me, keyed by user) only decides which shortcuts to offer.
  // "all" = confirmed HQ_ADMIN; anything else (MEMBER, loading, failure) = "unscoped".
  const tenants = useQuery(myTenantsQueryOptions(protectedApi, context?.userId))
  const roleMode = tenants.isSuccess ? reviewableBranchMode(tenants.data, context?.tenantId) : null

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

  if (!ready) {
    return (
      <div className="space-y-6">
        <PageHeader title={t("dashboard.title")} />
        <EmptyState title={t("dashboard.noTenant.title")} description={t("dashboard.noTenant.description")}
          action={<Button asChild><Link to="/tenants/select">{t("dashboard.access.selectTenant")}</Link></Button>} />
      </div>
    )
  }

  const branches = query.data?.branches
  const refreshing = query.isFetching
  const showData = Boolean(branches) && !query.isError
  const summary = showData ? summarizeDashboard(branches) : null
  const fetchedAt = showData ? formatFetchedAt(query.dataUpdatedAt, i18n.resolvedLanguage) : null

  return (
    <div className="space-y-6">
      <PageHeader title={t("dashboard.title")} description={t("dashboard.description")}
        actions={(
          <Button type="button" variant="outline" disabled={refreshing} aria-busy={refreshing}
            onClick={() => query.refetch({ cancelRefetch: false })}>
            <RefreshCw aria-hidden="true" />
            {t(refreshing ? "dashboard.actions.refreshing" : "dashboard.actions.refresh")}
          </Button>
        )} />

      {/* The time the data reached this browser, not a server-side update time. */}
      {showData && (
        <p role="status" className="text-xs text-muted-foreground">
          {refreshing ? t("dashboard.refreshingNotice")
            : fetchedAt && t("dashboard.fetchedAt", { time: fetchedAt })}
        </p>
      )}

      {(query.isPending || (query.isError && refreshing)) && <LoadingState message={t("dashboard.loading")} />}
      {query.isError && !refreshing && (
        <ErrorState message={t(getDashboardErrorKey(query.error))}
          onRetry={canRetryDashboard(query.error) ? () => query.refetch({ cancelRefetch: false }) : undefined} />
      )}

      {showData && (branches.length === 0 ? (
        <div className="rounded-lg border">
          <EmptyState title={t("dashboard.empty.title")} description={t("dashboard.empty.description")} />
        </div>
      ) : (
        <>
          {summary && <DashboardSummary summary={summary} roleMode={roleMode} />}

          <section aria-labelledby="dashboard-branches-title" aria-busy={refreshing} className="space-y-3">
            <div className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1">
              <h2 id="dashboard-branches-title" className="text-lg font-semibold">{t("dashboard.branchList.label")}</h2>
              <p className="text-xs text-muted-foreground">{t("dashboard.branchList.linkNote")}</p>
            </div>
            <ul aria-label={t("dashboard.branchList.label")}
              className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
              {branches.map(branch => (
                <li key={branch.branchId} className="min-w-0">
                  <DashboardBranchCard branch={branch} links={dashboardBranchLinks(branch, roleMode)} />
                </li>
              ))}
            </ul>
            {roleMode === "all" && (
              <p className="text-xs text-muted-foreground">{t("dashboard.branchList.reviewQueueNote")}</p>
            )}
          </section>
        </>
      ))}
    </div>
  )
}
