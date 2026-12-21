import { useRef, useState } from "react"
import { useQuery, useQueryClient } from "@tanstack/react-query"
import { getApiErrorKey } from "@/api/errorMessages"
import { protectedApi } from "@/api/protectedApi"
import { Link, useOutletContext, useParams, useSearchParams } from "react-router"
import { useTranslation } from "react-i18next"
import { EmptyState } from "@/components/common/EmptyState"
import { PageHeader } from "@/components/layout/PageHeader"
import { MembershipRoleForm } from "../components/MembershipRoleForm"
import { membershipEditorOptions, organizationId, updateBranchMembership, updateMembership } from "../api/organizationQueries"
import { myTenantsQueryOptions } from "../api/myTenantsQuery"
import { OrganizationQueryState } from "../components/OrganizationPageControls"
import { useOrganizationRole } from "../hooks/useOrganizationRole"
import { useActiveBranches } from "../hooks/useActiveBranches"
import { isTenantCreationUnconfirmed as isUnconfirmed } from "../api/createTenantMutation"
import { nativeSelectClassName } from "@/components/ui/nativeSelect"

export default function MembershipEditPage() {
  const { membershipId } = useParams()
  const [params] = useSearchParams()
  const branchId = params.get("branchId")
  return <MembershipEditor key={`${membershipId}:${branchId}`} membershipId={membershipId} branchId={branchId} />
}

function MembershipEditor({ membershipId, branchId }) {
  const { t } = useTranslation()
  const context = useOutletContext()
  const queryClient = useQueryClient()
  const role = useOrganizationRole()
  const branches = useActiveBranches()
  const hqAdmin = role.role === "HQ_ADMIN"
  const routeBranch = organizationId.safeParse(branchId).success ? branchId : null
  const options = membershipEditorOptions(protectedApi, context, {
    membershipId, branchId: hqAdmin ? null : routeBranch,
    enabled: Boolean(role.role && (hqAdmin || routeBranch)),
  })
  const query = useQuery(options)
  const member = query.isSuccess ? query.data : null
  const [selectedBranchId, setSelectedBranchId] = useState(routeBranch ?? "")
  const [saved, setSaved] = useState(false)
  const [uncertain, setUncertain] = useState(false)
  const [saving, setSaving] = useState(false)
  const inFlight = useRef(false)
  const activeBranches = (branches.data ?? []).filter(branch => hqAdmin || branch.id === routeBranch)
  const selectedBranch = activeBranches.find(branch => branch.id === selectedBranchId)

  if (!role.isSuccess) return <OrganizationQueryState query={role} />
  if (options.enabled && !query.isSuccess) return <OrganizationQueryState query={query} />

  if (!member) {
    return (
      <div className="space-y-6">
        <PageHeader title={t("organization.members.edit.title")} />

        <EmptyState
          title={t("notFound.title")}
          description={t("notFound.description")}
          action={
            <Link
              to="/organization/members"
              className="text-sm font-medium text-primary underline"
            >
              {t("organization.members.title")}
            </Link>
          }
        />
      </div>
    )
  }

  const assignment = member.branches.find(
    assignment => assignment.branchId === selectedBranchId,
  )

  async function save(operation) {
    if (inFlight.current || uncertain) return { ok: false }
    inFlight.current = true
    setSaved(false)
    setSaving(true)
    try {
      await operation()
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["organization", "memberships", context.userId, context.tenantId] }),
        queryClient.invalidateQueries({ queryKey: myTenantsQueryOptions(protectedApi, context.userId).queryKey }),
      ])
      setSaved(true)
      return { ok: true }
    } catch (error) {
      if (isUnconfirmed(error)) setUncertain(true)
      return { ok: false, errorKey: error.code === "ORG_MEMBERSHIP_CONFLICT"
        ? "organization.members.edit.errors.conflict" : getApiErrorKey(error) }
    } finally {
      inFlight.current = false
      setSaving(false)
    }
  }

  return (
    <div className="space-y-6">
      <Link
        to="/organization/members"
        className="text-sm font-medium text-primary underline"
      >
        {t("organization.members.title")}
      </Link>

      <PageHeader
        title={t("organization.members.edit.title")}
        description={member.displayName ?? member.userId}
      />

      {uncertain && <p role="alert">{t("organization.mutationUnconfirmed")}</p>}
      <OrganizationQueryState query={branches} />

      {saved && (
        <p
          role="status"
          className="rounded-md border bg-primary/5 p-3 text-sm text-primary"
        >
          {t("organization.members.edit.saved")}
        </p>
      )}

      {hqAdmin && <section className="max-w-xl space-y-4 rounded-xl border bg-card p-4 sm:p-6">
        <h2 className="text-lg font-semibold">
          {t("organization.members.edit.tenantTitle")}
        </h2>

        <MembershipRoleForm
          key={`${member.id}:${member.role}:${member.status}`}
          scope="tenant"
          initialValues={{
            role: member.role,
            status: member.status,
          }}
          onSubmit={values => save(() => updateMembership(protectedApi, member.id, values))}
          disabled={saving || uncertain}
        />
      </section>}

      <section className="max-w-xl space-y-4 rounded-xl border bg-card p-4 sm:p-6">
        <h2 className="text-lg font-semibold">
          {t("organization.members.edit.branchTitle")}
        </h2>

        <div className="grid gap-2">
          <label
            htmlFor="membership-edit-branch"
            className="text-sm font-medium"
          >
            {t("organization.members.filter.branch")}
          </label>

          <select
            id="membership-edit-branch"
            value={selectedBranch ? selectedBranchId : ""}
            disabled={saving || uncertain || !branches.isSuccess}
            onChange={event => {
              setSelectedBranchId(event.target.value)
              setSaved(false)
            }}
            className={nativeSelectClassName}
          >
            <option value="">
              {t("organization.members.edit.selectBranch")}
            </option>

            {activeBranches.map(branch => (
              <option key={branch.id} value={branch.id}>
                {branch.name}
              </option>
            ))}
          </select>
        </div>

        {member.status !== "ACTIVE" && (
          <p role="status" className="text-sm text-muted-foreground">
            {t("organization.members.edit.errors.membershipInactive")}
          </p>
        )}

        {selectedBranch && (
          <>
            {!assignment && member.status === "ACTIVE" && (
              <p className="text-sm text-muted-foreground">
                {t("organization.members.edit.newAssignment")}
              </p>
            )}

            <MembershipRoleForm
              key={`${member.id}:${selectedBranchId}:${assignment?.role}:${assignment?.status}`}
              scope="branch"
              initialValues={{
                role: assignment?.role ?? "STAFF",
                status: assignment?.status ?? "ACTIVE",
              }}
              onSubmit={values => save(() => updateBranchMembership(protectedApi, member.id, selectedBranchId, values))}
              staffOnly={!hqAdmin}
              disabled={saving || uncertain || member.status !== "ACTIVE" || (!hqAdmin && (member.role === "HQ_ADMIN" || assignment?.role === "MANAGER"))}
            />
          </>
        )}
      </section>
    </div>
  )
}
