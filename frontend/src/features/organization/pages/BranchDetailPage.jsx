import { Link, useOutletContext, useParams } from "react-router"
import { useTranslation } from "react-i18next"
import { EmptyState } from "@/components/common/EmptyState"
import { PageHeader } from "@/components/layout/PageHeader"
import { useQuery } from "@tanstack/react-query"
import { protectedApi } from "@/api/protectedApi"
import { branchDetailsQueryOptions } from "../api/branchApi"
import { OrganizationQueryState } from "../components/OrganizationPageControls"
import { useOrganizationRole } from "../hooks/useOrganizationRole"
import { Button } from "@/components/ui/button"

export default function BranchDetailPage() {
  const { t } = useTranslation()
  const { branchId } = useParams()
  const context = useOutletContext()
  const options = branchDetailsQueryOptions(protectedApi, { ...context, branchId })
  const query = useQuery(options)
  const { role } = useOrganizationRole()
  const branch = query.isSuccess ? query.data : null

  return (
    <div className="space-y-6">
      <Link
        to="/organization/branches"
        className="text-sm font-medium text-primary underline"
      >
        {t("organization.branches.title")}
      </Link>

      {branch ? (
        <>
          <PageHeader
            title={branch.name}
            actions={role === "HQ_ADMIN" && (
              <Button asChild>
                <Link to={`/organization/branches/${branch.id}/edit`}>
                  {t("organization.branches.edit.title")}
                </Link>
              </Button>
            )}
          />
          <p>{branch.address || t("organization.branches.addressNotSet")}</p>
          <p>{t(`organization.branches.status.${branch.status}`)}</p>
        </>
      ) : options.enabled && query.error?.status !== 404 ? <OrganizationQueryState query={query} /> : (
        <EmptyState
          title={t("notFound.title")}
          description={t("notFound.description")}
        />
      )}
    </div>
  )
}
