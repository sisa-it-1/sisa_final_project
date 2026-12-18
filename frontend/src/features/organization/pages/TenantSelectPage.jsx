import { useQuery } from "@tanstack/react-query"
import { Building2 } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link } from "react-router"
import { getApiErrorKey } from "@/api/errorMessages"
import { protectedApi } from "@/api/protectedApi"
import { EmptyState } from "@/components/common/EmptyState"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { Button } from "@/components/ui/button"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { myTenantsQueryOptions } from "../api/myTenantsQuery"

export default function TenantSelectPage() {
  const { t } = useTranslation()
  const { user } = useAuth()
  const { data, error, isPending, isFetching, isError, refetch } =
    useQuery(myTenantsQueryOptions(protectedApi, user?.userId))
  const showLoading = isPending || (isError && isFetching)
  const showResults = !showLoading && !isError
  const canRetry = ![401, 403, 429].includes(error?.status)

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.tenants.title")}
        description={t("organization.tenants.membershipsDescription")}
      />

      {showLoading && <LoadingState />}

      {!showLoading && isError && (
        <ErrorState
          message={t(getApiErrorKey(error))}
          onRetry={canRetry ? () => refetch({ cancelRefetch: false }) : undefined}
        />
      )}

      {showResults && data.length === 0 && (
        <EmptyState
          title={t("organization.tenants.emptyTitle")}
          description={t("organization.tenants.emptyDescription")}
          action={
            <Button asChild>
              <Link to="/tenants/new">
                {t("organization.tenants.create.button")}
              </Link>
            </Button>
          }
        />
      )}

      {showResults && data.length > 0 && (
        <ul className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {data.map(tenant => (
            <li
              key={tenant.tenantId}
              className="flex items-start gap-3 rounded-xl border bg-card p-4 text-card-foreground"
            >
              <div className="flex size-12 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-primary">
                <Building2 aria-hidden="true" className="size-6" />
              </div>

              <div className="min-w-0 flex-1 space-y-2">
                <h2 className="font-semibold wrap-anywhere">{tenant.name}</h2>
                <span
                  className={`inline-flex rounded-full px-2.5 py-1 text-xs font-medium ${
                    tenant.role === "HQ_ADMIN"
                      ? "bg-primary/10 text-primary"
                      : "bg-muted text-muted-foreground"
                  }`}
                >
                  {t(`organization.members.tenantRole.${tenant.role}`)}
                </span>
              </div>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}
