import { useState } from "react"
import { Link, useParams } from "react-router"
import { useTranslation } from "react-i18next"
import { EmptyState } from "@/components/common/EmptyState"
import { PageHeader } from "@/components/layout/PageHeader"
import { MembershipRoleForm } from "../components/MembershipRoleForm"
import {
  mockBranches,
  mockMemberships,
  updateMockTenantMembership,
  putMockBranchMembership,
} from "../mocks/organization"

export default function MembershipEditPage() {
  const { membershipId } = useParams()

  return <MembershipEditor key={membershipId} membershipId={membershipId} />
}

function MembershipEditor({ membershipId }) {
  const { t } = useTranslation()

  const [member, setMember] = useState(() =>
    mockMemberships.find(member => member.id === membershipId),
  )

  const [selectedBranchId, setSelectedBranchId] = useState("")
  const [saved, setSaved] = useState(false)

  const activeBranches = mockBranches.filter(
    branch => branch.status === "ACTIVE",
  )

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

  function handleTenantUpdate(values) {
    setSaved(false)

    const result = updateMockTenantMembership(member.id, values)

    if (result.ok) {
      setMember(result.membership)
      setSaved(true)
    }

    return result
  }

  function handleBranchUpdate(values) {
    setSaved(false)

    const result = putMockBranchMembership(member.id, selectedBranchId, values)

    if (result.ok) {
      setMember(result.membership)
      setSaved(true)
    }

    return result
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
        description={member.displayName}
      />

      <p className="text-sm text-muted-foreground">
        {t("organization.members.mockNotice")}
      </p>

      {saved && (
        <p
          role="status"
          className="rounded-md border bg-primary/5 p-3 text-sm text-primary"
        >
          {t("organization.members.edit.saved")}
        </p>
      )}

      <section className="max-w-xl space-y-4 rounded-xl border bg-card p-4 sm:p-6">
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
          onSubmit={handleTenantUpdate}
        />
      </section>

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
            value={selectedBranchId}
            onChange={event => {
              setSelectedBranchId(event.target.value)
              setSaved(false)
            }}
            className="h-11 rounded-md border bg-background px-3 text-sm"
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

        {selectedBranchId && (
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
              onSubmit={handleBranchUpdate}
              disabled={member.status !== "ACTIVE"}
            />
          </>
        )}
      </section>
    </div>
  )
}
