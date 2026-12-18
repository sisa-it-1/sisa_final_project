import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { useNavigate, useOutletContext, useParams } from "react-router"
import { useTranslation } from "react-i18next"
import { getApiErrorKey } from "@/api/errorMessages"
import { protectedApi } from "@/api/protectedApi"
import { EmptyState } from "@/components/common/EmptyState"
import { PageHeader } from "@/components/layout/PageHeader"
import { branchDetailsQueryOptions, updateBranchMutationOptions } from "../api/branchApi"
import { isTenantCreationUnconfirmed as isUnconfirmed } from "../api/createTenantMutation"
import { BranchForm } from "../components/BranchForm"
import { OrganizationQueryState } from "../components/OrganizationPageControls"
import { useOrganizationRole } from "../hooks/useOrganizationRole"

export default function BranchEditPage() {
  const { t } = useTranslation()
  const { branchId } = useParams()
  const navigate = useNavigate()
  const context = { ...useOutletContext(), branchId }
  const queryClient = useQueryClient()
  const roleQuery = useOrganizationRole()
  const options = branchDetailsQueryOptions(protectedApi, context)
  const details = useQuery(options)
  const mutation = useMutation(updateBranchMutationOptions(protectedApi, queryClient, context))
  const branch = details.data
  const back = () => navigate(`/organization/branches/${branchId}`)

  async function handleUpdate({ name, address }) {
    try {
      await mutation.mutateAsync({
        name, address: address === (branch.address ?? "") ? undefined : address.trim() ? address : null,
      })
      navigate(`/organization/branches/${branchId}`, { replace: true })
    } catch (error) {
      return { errorKey: error.code === "ORG_BRANCH_CONFLICT" ? "organization.branches.conflict" : getApiErrorKey(error) }
    }
  }

  return <div className="space-y-6">
    <PageHeader title={t("organization.branches.edit.title")} />
    {options.enabled ? <OrganizationQueryState query={details} /> : <EmptyState title={t("notFound.title")} />}
    <OrganizationQueryState query={roleQuery} />
    {details.isSuccess && roleQuery.isSuccess && (roleQuery.role === "HQ_ADMIN" ? (
      <div className="max-w-xl rounded-xl border bg-card p-4 sm:p-6">
        <BranchForm key={branch.id} initialValues={branch} submitLabel={t("organization.branches.form.update")}
          onSubmit={handleUpdate} unconfirmed={isUnconfirmed(mutation.error)} onCancel={back} />
      </div>
    ) : <p role="alert">{t("errors.security.accessDenied")}</p>)}
  </div>
}
