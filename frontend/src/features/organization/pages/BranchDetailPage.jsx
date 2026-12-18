import { Link, useParams } from "react-router"
import { useTranslation } from "react-i18next"
import { EmptyState } from "@/components/common/EmptyState"
import { PageHeader } from "@/components/layout/PageHeader"
import { mockBranches } from "../mocks/organization"
import { Button } from "@/components/ui/button"

export default function BranchDetailPage() {
  const { t } = useTranslation()
  const { branchId } = useParams()
  const branch = mockBranches.find(branch => branch.id === branchId)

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
            actions={
              <Button asChild>
                <Link to={`/organization/branches/${branch.id}/edit`}>
                  {t("organization.branches.edit.title")}
                </Link>
              </Button>
            }
          />
          <p>{branch.address || t("organization.branches.addressNotSet")}</p>
          <p>{t(`organization.branches.status.${branch.status}`)}</p>
        </>
      ) : (
        <EmptyState
          title={t("notFound.title")}
          description={t("notFound.description")}
        />
      )}
    </div>
  )
}
