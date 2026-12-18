import { Store, UserRound } from "lucide-react"
import { useEffect, useState } from "react"
import { useTranslation } from "react-i18next"
import { Link, useSearchParams } from "react-router"
import { EmptyState } from "@/components/common/EmptyState"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { mockBranches, mockMemberships } from "../mocks/organization"

export default function MembershipListPage() {
  const { t } = useTranslation()
  const [searchParams] = useSearchParams()

  const scenario = searchParams.get("scenario")
  const simulateError = scenario === "error"
  const memberships = scenario === "empty" ? [] : mockMemberships

  const [selectedBranchId, setSelectedBranchId] = useState("")
  const [isLoading, setIsLoading] = useState(true)
  const [hasError, setHasError] = useState(false)
  const [attempt, setAttempt] = useState(0)

  const activeBranches = mockBranches.filter(
    branch => branch.status === "ACTIVE",
  )

  const filteredMemberships = memberships.filter(
    member =>
      selectedBranchId === "" ||
      member.branches.some(
        assignment =>
          assignment.branchId === selectedBranchId &&
          assignment.status === "ACTIVE",
      ),
  )

  const isEmpty = filteredMemberships.length === 0

  useEffect(() => {
    const timeoutId = setTimeout(() => {
      setHasError(simulateError && attempt === 0)
      setIsLoading(false)
    }, 800)

    return () => clearTimeout(timeoutId)
  }, [attempt, simulateError])

  function retry() {
    setHasError(false)
    setIsLoading(true)
    setAttempt(previous => previous + 1)
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.members.title")}
        description={t("organization.members.description")}
      />

      <p className="text-sm text-muted-foreground">
        {t("organization.members.mockNotice")}
      </p>

      <div className="grid max-w-xs gap-2">
        <label
          htmlFor="membership-branch-filter"
          className="text-sm font-medium"
        >
          {t("organization.members.filter.branch")}
        </label>

        <select
          id="membership-branch-filter"
          value={selectedBranchId}
          onChange={event => setSelectedBranchId(event.target.value)}
          disabled={isLoading || hasError}
          className="h-11 rounded-md border bg-background px-3 text-sm disabled:opacity-50"
        >
          <option value="">
            {t("organization.members.filter.allBranches")}
          </option>

          {activeBranches.map(branch => (
            <option key={branch.id} value={branch.id}>
              {branch.name}
            </option>
          ))}
        </select>
      </div>

      {isLoading && <LoadingState />}

      {!isLoading && hasError && <ErrorState onRetry={retry} />}

      {!isLoading && !hasError && isEmpty && <EmptyState />}

      {!isLoading && !hasError && !isEmpty && (
        <ul className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {filteredMemberships.map(member => (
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
                      to={`/organization/members/${member.id}/edit`}
                      className="hover:underline focus-visible:underline"
                    >
                      {member.displayName}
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
                      const branch = mockBranches.find(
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
    </div>
  )
}
