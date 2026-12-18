import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { Link, useNavigate } from "react-router"
import { useTranslation } from "react-i18next"
import { getApiErrorKey } from "@/api/errorMessages"
import { protectedApi } from "@/api/protectedApi"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { Button } from "@/components/ui/button"
import { useAuth } from "@/features/auth/hooks/useAuth"
import {
  createTenantMutationOptions,
  isTenantCreationUnconfirmed,
} from "../api/createTenantMutation"
import { myTenantsQueryOptions } from "../api/myTenantsQuery"
import TenantForm from "../components/TenantForm"

export default function TenantCreatePage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { user } = useAuth()
  const queryClient = useQueryClient()
  const listOptions = myTenantsQueryOptions(protectedApi, user?.userId)
  const tenants = useQuery(listOptions)
  const creation = useMutation(
    createTenantMutationOptions(protectedApi, queryClient, user?.userId),
  )
  const unconfirmed = isTenantCreationUnconfirmed(creation.error)

  async function handleCreateTenant(values) {
    try {
      await creation.mutateAsync(values)
      navigate("/tenants/select")
      return { ok: true }
    } catch (error) {
      if (isTenantCreationUnconfirmed(error)) {
        await queryClient.invalidateQueries({
          queryKey: listOptions.queryKey,
          exact: true,
          refetchType: "none",
        })
      }
      return {
        ok: false,
        errorKey: error?.code === "ORG_FORBIDDEN"
          ? "organization.tenants.create.forbidden"
          : getApiErrorKey(error),
      }
    }
  }

  const canRetry = ![401, 403, 429].includes(tenants.error?.status)
  const showLoading = tenants.isPending || (tenants.isError && tenants.isFetching)

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.tenants.create.title")}
        description={t("organization.tenants.create.description")}
      />

      {unconfirmed ? (
        <section className="max-w-xl space-y-4 rounded-xl border bg-card p-4 sm:p-6">
          <p role="alert" className="text-sm text-muted-foreground">
            {t("organization.tenants.create.unconfirmed")}
          </p>
          <Button asChild variant="outline">
            <Link to="/tenants/select">
              {t("organization.tenants.create.backToList")}
            </Link>
          </Button>
        </section>
      ) : showLoading ? (
        <LoadingState />
      ) : tenants.isError ? (
        <ErrorState
          message={t(getApiErrorKey(tenants.error))}
          onRetry={canRetry ? () => tenants.refetch({ cancelRefetch: false }) : undefined}
        />
      ) : tenants.data.length === 0 ? (
        <section className="max-w-xl rounded-xl border bg-card p-4 sm:p-6">
          <TenantForm
            mode="create"
            onSubmit={handleCreateTenant}
            onCancel={() => navigate("/tenants/select")}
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
