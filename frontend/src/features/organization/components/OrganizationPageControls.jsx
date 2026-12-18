import { Link, Outlet } from "react-router"
import { useTranslation } from "react-i18next"
import { getApiErrorKey } from "@/api/errorMessages"
import { EmptyState } from "@/components/common/EmptyState"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { Button } from "@/components/ui/button"
import { useAuth } from "@/features/auth/hooks/useAuth"

export function TenantRequired() {
  const { t } = useTranslation()
  const { user, scope, tenantId } = useAuth()
  if (scope === "TENANT" && tenantId) return <Outlet key={tenantId} context={{ userId: user.userId, tenantId }} />

  return <EmptyState title={t("organization.tenants.settings.noTenant")} action={
    <Button asChild><Link to="/tenants/select">{t("organization.tenants.settings.selectTenant")}</Link></Button>
  } />
}

export function OrganizationQueryState({ query }) {
  const { t } = useTranslation()
  if (query.isPending || (query.isError && query.isFetching)) return <LoadingState />
  if (!query.isError) return null
  const retry = ![401, 403, 404, 429].includes(query.error.status)
  return <ErrorState message={t(getApiErrorKey(query.error))}
    onRetry={retry ? () => query.refetch({ cancelRefetch: false }) : undefined} />
}

export function OrganizationPagination({ data, onPage, disabled = false }) {
  const { t } = useTranslation()
  if (data.totalPages < 2 && data.page === 0) return null
  return (
    <div className="flex flex-wrap items-center gap-3">
      <Button type="button" variant="outline" disabled={disabled || data.page === 0}
        onClick={() => onPage(data.page - 1)}>{t("organization.pagination.previous")}</Button>
      <span role="status">{t("organization.pagination.position", {
        page: data.page + 1, total: data.totalPages,
      })}</span>
      <Button type="button" variant="outline" disabled={disabled || data.page + 1 >= data.totalPages}
        onClick={() => onPage(data.page + 1)}>{t("organization.pagination.next")}</Button>
    </div>
  )
}
