import { useMutation, useQueryClient } from "@tanstack/react-query"
import { useNavigate, useOutletContext } from "react-router"
import { useTranslation } from "react-i18next"
import { getApiErrorKey } from "@/api/errorMessages"
import { protectedApi } from "@/api/protectedApi"
import { PageHeader } from "@/components/layout/PageHeader"
import { createBranchMutationOptions } from "../api/branchApi"
import { isTenantCreationUnconfirmed as isUnconfirmed } from "../api/createTenantMutation"
import { BranchForm } from "../components/BranchForm"
import { OrganizationQueryState } from "../components/OrganizationPageControls"
import { useOrganizationRole } from "../hooks/useOrganizationRole"

export default function BranchCreatePage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const context = useOutletContext()
  const queryClient = useQueryClient()
  const roleQuery = useOrganizationRole()
  const mutation = useMutation(createBranchMutationOptions(protectedApi, queryClient, context))
  const back = () => navigate("/organization/branches")

  async function handleCreate(values) {
    try {
      const branch = await mutation.mutateAsync(values)
      navigate(`/organization/branches/${branch.id}`, { replace: true })
    } catch (error) {
      return { errorKey: error.code === "ORG_BRANCH_CONFLICT" ? "organization.branches.conflict" : getApiErrorKey(error) }
    }
  }

  return <div className="space-y-6">
    <PageHeader title={t("organization.branches.create.title")} />
    <OrganizationQueryState query={roleQuery} />
    {roleQuery.isSuccess && (roleQuery.role === "HQ_ADMIN" ? (
      <div className="max-w-xl rounded-xl border bg-card p-4 sm:p-6">
        <BranchForm submitLabel={t("organization.branches.form.create")} onSubmit={handleCreate}
          unconfirmed={isUnconfirmed(mutation.error)} onCancel={back} />
      </div>
    ) : <p role="alert">{t("errors.security.accessDenied")}</p>)}
  </div>
}
