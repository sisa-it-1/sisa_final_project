import { Building2, Check } from "lucide-react"
import { useEffect, useState } from "react"
import { useTranslation } from "react-i18next"
import { PageHeader } from "@/components/layout/PageHeader"
import { LoadingState } from "@/components/common/LoadingState"
import { EmptyState } from "@/components/common/EmptyState"
import { ErrorState } from "@/components/common/ErrorState"
import { Button } from "@/components/ui/button"
import {
  mockTenants,
  selectMockTenant,
  getMockSelectedTenant,
} from "../mocks/organization"
import { Link } from "react-router"

const mockScenario = "success"

export default function TenantSelectPage() {
  const { t } = useTranslation()

  const [tenants, setTenants] = useState([])
  const [selectedTenantId, setSelectedTenantId] = useState(
    () => getMockSelectedTenant()?.tenantId ?? null,
  )
  const [status, setStatus] = useState("loading")
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    const timeoutId = setTimeout(() => {
      if (mockScenario === "error" && attempt === 0) {
        setStatus("error")
        return
      }

      setTenants(mockScenario === "empty" ? [] : [...mockTenants])

      setStatus("success")
    }, 800)

    return () => clearTimeout(timeoutId)
  }, [attempt])

  const selectedTenant = tenants.find(
    tenant => tenant.tenantId === selectedTenantId,
  )

  function handleSelectTenant(tenantId) {
    const result = selectMockTenant(tenantId)

    if (result.ok) {
      setSelectedTenantId(result.tenant.tenantId)
    }
  }

  function retry() {
    setStatus("loading")
    setAttempt(previous => previous + 1)
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.tenants.title")}
        description={t("organization.tenants.description")}
      />

      <p className="text-sm text-muted-foreground">
        {t("organization.tenants.mockNotice")}
      </p>

      {status === "loading" && <LoadingState />}

      {status === "error" && <ErrorState onRetry={retry} />}

      {status === "success" && selectedTenant && (
        <p
          role="status"
          className="rounded-md border bg-primary/10 p-3 text-sm text-primary"
        >
          {t("organization.tenants.selectedMessage", {
            name: selectedTenant.name,
          })}
        </p>
      )}

      {status === "success" && tenants.length === 0 && (
        <div className="space-y-4">
          <EmptyState
            title={t("organization.tenants.emptyTitle")}
            description={t("organization.tenants.emptyDescription")}
          />

          {mockTenants.length === 0 && (
            <div className="flex justify-center">
              <Button asChild>
                <Link to="/tenants/new">
                  {t("organization.tenants.create.button")}
                </Link>
              </Button>
            </div>
          )}
        </div>
      )}

      {status === "success" && tenants.length > 0 && (
        <ul className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {tenants.map(tenant => {
            const isSelected = tenant.tenantId === selectedTenantId

            return (
              <li
                key={tenant.tenantId}
                className={`space-y-4 rounded-xl border bg-card p-4 text-card-foreground ${
                  isSelected ? "border-primary ring-1 ring-primary" : ""
                }`}
              >
                <div className="flex items-start gap-3">
                  <div className="flex size-12 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-primary">
                    <Building2 aria-hidden="true" className="size-6" />
                  </div>

                  <div className="min-w-0 flex-1 space-y-2">
                    <h2 className="font-semibold wrap-anywhere">
                      {tenant.name}
                    </h2>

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

                  {isSelected && (
                    <Check
                      aria-hidden="true"
                      className="size-5 shrink-0 text-primary"
                    />
                  )}
                </div>

                <Button
                  type="button"
                  variant={isSelected ? "outline" : "default"}
                  disabled={isSelected}
                  className="w-full"
                  onClick={() => handleSelectTenant(tenant.tenantId)}
                >
                  {t(
                    isSelected
                      ? "organization.tenants.selected"
                      : "organization.tenants.select",
                  )}
                </Button>
              </li>
            )
          })}
        </ul>
      )}
    </div>
  )
}
