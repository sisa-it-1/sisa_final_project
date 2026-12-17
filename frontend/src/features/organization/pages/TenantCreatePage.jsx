import { Link, useNavigate } from "react-router"
import { useTranslation } from "react-i18next"
import { PageHeader } from "@/components/layout/PageHeader"
import { Button } from "@/components/ui/button"
import TenantForm from "../components/TenantForm"
import { mockTenants, createMockTenant } from "../mocks/organization"

export default function TenantCreatePage() {
  const { t } = useTranslation()
  const navigate = useNavigate()

  const canCreate = mockTenants.length === 0

  function handleCreateTenant(values) {
    const result = createMockTenant(values)

    if (result.ok) {
      navigate("/tenants/select")
    }

    return result
  }

  function handleCancel() {
    navigate("/tenants/select")
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.tenants.create.title")}
        description={t("organization.tenants.create.description")}
      />

      <p className="text-sm text-muted-foreground">
        {t("organization.tenants.mockNotice")}
      </p>

      {canCreate ? (
        <section className="max-w-xl rounded-xl border bg-card p-4 sm:p-6">
          <TenantForm
            mode="create"
            onSubmit={handleCreateTenant}
            onCancel={handleCancel}
          />
        </section>
      ) : (
        <section className="max-w-xl space-y-4 rounded-xl border bg-card p-4 sm:p-6">
          <p role="alert" className="text-sm text-muted-foreground">
            {t("organization.tenants.create.forbidden")}
          </p>

          <Button asChild variant="outline">
            <Link to="/tenants/select">
              {t("organization.tenants.create.backToList")}
            </Link>
          </Button>
        </section>
      )}
    </div>
  )
}
