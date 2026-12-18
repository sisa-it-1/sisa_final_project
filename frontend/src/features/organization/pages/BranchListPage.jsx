import { MapPin, Store } from "lucide-react"
import { useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { protectedApi } from "@/api/protectedApi"
import { useTranslation } from "react-i18next"
import { PageHeader } from "@/components/layout/PageHeader"
import { branchListQueryOptions } from "../api/branchListQuery"
import { OrganizationPagination, OrganizationQueryState } from "../components/OrganizationPageControls"
import { useOrganizationRole } from "../hooks/useOrganizationRole"
import { EmptyState } from "@/components/common/EmptyState"
import { Link, useOutletContext } from "react-router"
import { Button } from "@/components/ui/button"

export default function BranchListPage() {
  const { t } = useTranslation()
  const context = useOutletContext()
  const [page, setPage] = useState(0)
  const query = useQuery(branchListQueryOptions(protectedApi, { ...context, page }))
  const { role } = useOrganizationRole()
  const branches = query.data?.items ?? []

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.branches.title")}
        description={t("organization.branches.description")}
        actions={role === "HQ_ADMIN" && (
          <Button asChild>
            <Link to="/organization/branches/new">
              {t("organization.branches.create.title")}
            </Link>
          </Button>
        )}
      />

      <OrganizationQueryState query={query} />
      {query.isSuccess && branches.length === 0 && <EmptyState />}

      {query.isSuccess && branches.length > 0 && (
        <ul className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {branches.map(branch => (
            <li
              key={branch.id}
              className="rounded-xl border bg-card p-4 text-card-foreground"
            >
              <div className="flex items-start gap-3">
                <div className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-primary">
                  <Store aria-hidden="true" className="size-5" />
                </div>

                <div className="min-w-0 flex-1 space-y-2">
                  <h2 className="font-semibold wrap-anywhere">
                    <Link
                      to={`/organization/branches/${branch.id}`}
                      className="hover:underline focus-visible:underline"
                    >
                      {branch.name}
                    </Link>
                  </h2>

                  <div className="flex items-start gap-1 text-sm text-muted-foreground">
                    <MapPin aria-hidden="true" className="size-4 shrink-0" />

                    <span className="wrap-anywhere">
                      {branch.address ||
                        t("organization.branches.addressNotSet")}
                    </span>
                  </div>

                  <span
                    className={`inline-flex rounded-full px-2.5 py-1 text-xs font-medium ${
                      branch.status === "ACTIVE"
                        ? "bg-primary/10 text-primary"
                        : "bg-muted text-muted-foreground"
                    }`}
                  >
                    {t(`organization.branches.status.${branch.status}`)}
                  </span>
                </div>
              </div>
            </li>
          ))}
        </ul>
      )}
      {query.isSuccess && <OrganizationPagination data={query.data} onPage={setPage} />}
    </div>
  )
}
