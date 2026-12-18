import { Building2 } from "lucide-react"
import { useState } from "react"
import { Link, useNavigate } from "react-router"
import { useTranslation } from "react-i18next"
import { PageHeader } from "@/components/layout/PageHeader"
import { EmptyState } from "@/components/common/EmptyState"
import { Button } from "@/components/ui/button"
import TenantForm from "../components/TenantForm"
import { getMockSelectedTenant, updateMockTenant } from "../mocks/organization"

export default function TenantSettingsPage() {
  const { t } = useTranslation()
  const navigate = useNavigate()

  const [tenant, setTenant] = useState(() => getMockSelectedTenant())

  const [showSuccess, setShowSuccess] = useState(false)

  const canEdit = tenant?.role === "HQ_ADMIN"

  function handleUpdateTenant(values) {
    setShowSuccess(false)

    const result = updateMockTenant(tenant.tenantId, values)

    if (result.ok) {
      setTenant(result.tenant)
      setShowSuccess(true)
    }

    return result
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.tenants.settings.title")}
        description={t("organization.tenants.settings.description")}
      />

      <p className="text-sm text-muted-foreground">
        {t("organization.tenants.mockNotice")}
      </p>

      {!tenant ? (
        <div className="space-y-4">
          <EmptyState title={t("organization.tenants.settings.noTenant")} />

          <div className="flex justify-center">
            <Button asChild>
              <Link to="/tenants/select">
                {t("organization.tenants.settings.selectTenant")}
              </Link>
            </Button>
          </div>
        </div>
      ) : (
        <section className="max-w-xl space-y-6 rounded-xl border bg-card p-4 sm:p-6">
          <div className="flex items-start gap-3">
            <div className="flex size-12 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-primary">
              <Building2 aria-hidden="true" className="size-6" />
            </div>

            <div className="min-w-0 flex-1 space-y-1">
              <h2 className="text-lg font-semibold wrap-anywhere">
                {tenant.name}
              </h2>

              <p className="text-sm text-muted-foreground">
                {t(`organization.members.tenantRole.${tenant.role}`)}
              </p>
            </div>
          </div>

          <dl className="grid gap-4 border-y py-4 sm:grid-cols-2">
            <div className="space-y-1">
              <dt className="text-sm text-muted-foreground">
                {t("organization.tenants.settings.status")}
              </dt>

              <dd>
                <span className="inline-flex rounded-full bg-primary/10 px-2.5 py-1 text-xs font-medium text-primary">
                  {t("organization.tenants.settings.active")}
                </span>
              </dd>
            </div>

            <div className="space-y-1">
              <dt className="text-sm text-muted-foreground">
                {t("organization.tenants.settings.role")}
              </dt>

              <dd className="text-sm font-medium">
                {t(`organization.members.tenantRole.${tenant.role}`)}
              </dd>
            </div>
          </dl>

          {showSuccess && (
            <p
              role="status"
              className="rounded-md border bg-primary/10 p-3 text-sm text-primary"
            >
              {t("organization.tenants.settings.success")}
            </p>
          )}

          {canEdit ? (
            <TenantForm
              key={`${tenant.tenantId}:${tenant.name}`}
              mode="edit"
              initialName={tenant.name}
              onSubmit={handleUpdateTenant}
              onCancel={() => navigate("/tenants/select")}
            />
          ) : (
            <div className="space-y-4">
              <div className="space-y-2">
                <p className="text-sm font-medium">
                  {t("organization.tenants.form.name")}
                </p>

                <p className="rounded-md border bg-muted/50 p-3 text-sm wrap-anywhere">
                  {tenant.name}
                </p>
              </div>

              <p className="text-sm text-muted-foreground">
                {t("organization.tenants.settings.readOnly")}
              </p>

              <Button asChild variant="outline">
                <Link to="/tenants/select">
                  {t("organization.tenants.create.backToList")}
                </Link>
              </Button>
            </div>
          )}
        </section>
      )}
    </div>
  )
}
