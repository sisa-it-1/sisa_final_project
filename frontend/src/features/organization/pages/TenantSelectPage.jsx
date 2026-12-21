import { useQuery } from "@tanstack/react-query"
import { Building2, CircleCheck, LoaderCircle } from "lucide-react"
import { useState } from "react"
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
import { tenantRoleLabelKey } from "../lib/currentContext"

export default function TenantSelectPage() {
  const { t } = useTranslation()
  const { user, scope, tenantId, selectTenant } = useAuth()
  const [selectingId, setSelectingId] = useState(null)
  const [selectionError, setSelectionError] = useState(null)
  // 切替成功の案内は、認証側で新しい tenantId が確定したときだけ表示する
  const [switchedTo, setSwitchedTo] = useState(null)
  const { data, error, isPending, isFetching, isError, refetch } =
    useQuery(myTenantsQueryOptions(protectedApi, user?.userId))
  const showLoading = isPending || (isError && isFetching)
  const showResults = !showLoading && !isError
  const canRetry = ![401, 403, 429].includes(error?.status)
  const switchedName = scope === "TENANT" && switchedTo !== null && tenantId === switchedTo
    ? data?.find(tenant => tenant.tenantId === switchedTo)?.name : undefined

  async function handleSelect(id) {
    setSelectingId(id)
    setSelectionError(null)
    setSwitchedTo(null)
    try {
      await selectTenant(id)
      setSwitchedTo(id)
    } catch (failure) {
      if (failure.kind === "cancelled") return
      const key = failure.code === "ORG_MEMBERSHIP_REQUIRED"
        ? "organization.tenants.selectionMembershipRequired"
        : failure.kind === "busy" ? "organization.tenants.selectionBusy" : getApiErrorKey(failure)
      setSelectionError(key)
    } finally {
      setSelectingId(null)
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.tenants.title")}
        description={t("organization.tenants.description")}
      />

      {selectionError && <ErrorState message={t(selectionError)} />}

      {switchedName && (
        <p role="status" className="flex items-center gap-2 rounded-lg border border-success/30 bg-success/10 px-4 py-3 text-sm font-medium text-success">
          <CircleCheck aria-hidden="true" className="size-5 shrink-0" />
          <span className="min-w-0 wrap-anywhere">{t("organization.tenants.selectedMessage", { name: switchedName })}</span>
        </p>
      )}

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
          {data.map(tenant => {
            const selected = scope === "TENANT" && tenantId === tenant.tenantId
            const selecting = selectingId === tenant.tenantId
            return (
              <li
                key={tenant.tenantId}
                aria-current={selected ? "true" : undefined}
                className={`flex items-start gap-3 rounded-xl border bg-card p-4 text-card-foreground ${
                  selected ? "border-primary ring-1 ring-primary" : ""
                }`}
              >
                <div className="flex size-12 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-primary">
                  <Building2 aria-hidden="true" className="size-6" />
                </div>

                <div className="min-w-0 flex-1 space-y-2">
                  <h2 className="font-semibold wrap-anywhere">{tenant.name}</h2>
                  {selected && (
                    <p className="flex items-center gap-1 text-xs font-semibold text-primary">
                      <CircleCheck aria-hidden="true" className="size-4" />
                      {t("layout.context.currentTenant")}
                    </p>
                  )}
                  <span
                    className={`inline-flex rounded-full px-2.5 py-1 text-xs font-medium ${
                      tenant.role === "HQ_ADMIN"
                        ? "bg-primary/10 text-primary"
                        : "bg-muted text-muted-foreground"
                    }`}
                  >
                    {t(tenantRoleLabelKey(tenant.role))}
                  </span>
                  <div>
                    <Button
                      type="button"
                      size="sm"
                      variant={selected ? "outline" : "default"}
                      disabled={selected || selectingId !== null}
                      aria-label={selected ? t("organization.tenants.selectedMessage", { name: tenant.name })
                        : t("organization.tenants.selectCompany", { name: tenant.name })}
                      aria-busy={selecting}
                      onClick={() => handleSelect(tenant.tenantId)}
                    >
                      {selecting && <LoaderCircle aria-hidden="true" className="animate-spin motion-reduce:animate-none" />}
                      {t(selected ? "organization.tenants.selected"
                        : selecting ? "organization.tenants.switching"
                        : "organization.tenants.select")}
                    </Button>
                  </div>
                </div>
              </li>
            )
          })}
        </ul>
      )}
    </div>
  )
}
