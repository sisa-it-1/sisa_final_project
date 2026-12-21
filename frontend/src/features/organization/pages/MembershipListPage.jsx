import { Store, UserRound } from "lucide-react"
import { useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { protectedApi } from "@/api/protectedApi"
import { useTranslation } from "react-i18next"
import { Link, useOutletContext } from "react-router"
import { EmptyState } from "@/components/common/EmptyState"
import { PageHeader } from "@/components/layout/PageHeader"
import { membershipListOptions } from "../api/organizationQueries"
import { OrganizationPagination, OrganizationQueryState } from "../components/OrganizationPageControls"
import { useActiveBranches } from "../hooks/useActiveBranches"
import { useOrganizationRole } from "../hooks/useOrganizationRole"
import { nativeSelectClassName } from "@/components/ui/nativeSelect"

export default function MembershipListPage() {
  const { t } = useTranslation()
  const context = useOutletContext()
  const role = useOrganizationRole()
  const branches = useActiveBranches()
  const activeBranches = branches.data ?? []
  const [selectedBranchId, setSelectedBranchId] = useState("")
  const [status, setStatus] = useState("ACTIVE")
  const [page, setPage] = useState(0)
  const enabled = Boolean(role.role && (role.role === "HQ_ADMIN" || selectedBranchId))
  const query = useQuery(membershipListOptions(protectedApi, context, {
    branchId: selectedBranchId, status, page, enabled,
  }))
  const memberships = query.data?.items ?? []

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.members.title")}
        description={t("organization.members.description")}
      />

      <OrganizationQueryState query={role} />
      <OrganizationQueryState query={branches} />

      <div className="grid min-w-0 max-w-xs gap-2">
        <label
          htmlFor="membership-branch-filter"
          className="text-sm font-medium"
        >
          {t("organization.members.filter.branch")}
        </label>

        <select
          id="membership-branch-filter"
          value={selectedBranchId}
          onChange={event => { setSelectedBranchId(event.target.value); setPage(0) }}
          disabled={!branches.isSuccess}
          className={nativeSelectClassName}
        >
          <option value="">
            {t(role.role === "HQ_ADMIN" ? "organization.members.filter.allBranches" : "organization.members.edit.selectBranch")}
          </option>

          {activeBranches.map(branch => (
            <option key={branch.id} value={branch.id}>
              {branch.name}
            </option>
          ))}
        </select>
      </div>

      <label className="grid max-w-xs gap-2 text-sm font-medium">
        {t("organization.members.edit.status")}
        <select value={status} onChange={event => { setStatus(event.target.value); setPage(0) }}
          className={nativeSelectClassName}>
          {['ACTIVE', 'INACTIVE'].map(value => <option key={value} value={value}>{t(`organization.members.status.${value}`)}</option>)}
        </select>
      </label>
      {enabled && <OrganizationQueryState query={query} />}
      {query.isSuccess && memberships.length === 0 && <EmptyState />}
      {query.isSuccess && memberships.length > 0 && (
        <ul className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {memberships.map(member => (
            <li
              key={member.id}
              className="space-y-4 rounded-xl border bg-card p-4 text-card-foreground"
            >
              <div className="flex items-start gap-3">
                <div className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-primary">
                  <UserRound aria-hidden="true" className="size-5" />
                </div>

                <div className="min-w-0 flex-1 space-y-1">
                  <h2 className="font-semibold wrap-anywhere">
                    <Link
                      to={{
                        pathname: `/organization/members/${member.id}/edit`,
                        search: selectedBranchId ? new URLSearchParams({ branchId: selectedBranchId }).toString() : "",
                      }}
                      className="hover:underline focus-visible:underline"
                    >
                      {member.displayName ?? member.userId}
                    </Link>
                  </h2>

                  <p className="text-sm text-muted-foreground">
                    {t(`organization.members.tenantRole.${member.role}`)}
                  </p>
                </div>

                <span
                  className={`shrink-0 rounded-full px-2.5 py-1 text-xs font-medium ${
                    member.status === "ACTIVE"
                      ? "bg-primary/10 text-primary"
                      : "bg-muted text-muted-foreground"
                  }`}
                >
                  {t(`organization.members.status.${member.status}`)}
                </span>
              </div>

              <div className="space-y-2 border-t pt-4">
                <p className="text-sm font-medium">
                  {t("organization.members.affiliatedBranches")}
                </p>

                {member.branches.length === 0 ? (
                  <p className="text-sm text-muted-foreground">
                    {t("organization.members.noBranches")}
                  </p>
                ) : (
                  <ul className="space-y-2">
                    {member.branches.map(assignment => {
                      const branch = activeBranches.find(
                        branch => branch.id === assignment.branchId,
                      )

                      return (
                        <li
                          key={assignment.branchId}
                          className="flex items-start gap-2 rounded-md bg-muted/50 p-2"
                        >
                          <Store
                            aria-hidden="true"
                            className="mt-0.5 size-4 shrink-0 text-muted-foreground"
                          />

                          <div className="min-w-0 flex-1">
                            <p className="text-sm font-medium wrap-anywhere">
                              {branch?.name ||
                                t("organization.members.unknownBranch")}
                            </p>

                            <p className="text-xs text-muted-foreground">
                              {t(
                                `organization.members.branchRole.${assignment.role}`,
                              )}
                              {" · "}
                              {t(
                                `organization.members.status.${assignment.status}`,
                              )}
                            </p>
                          </div>
                        </li>
                      )
                    })}
                  </ul>
                )}
              </div>
            </li>
          ))}
        </ul>
      )}
      {query.isSuccess && <OrganizationPagination data={query.data} onPage={setPage} />}
    </div>
  )
}
