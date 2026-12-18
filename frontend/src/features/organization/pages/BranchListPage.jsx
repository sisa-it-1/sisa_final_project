import { MapPin, Store } from "lucide-react"
import { useEffect, useState } from "react"
import { useTranslation } from "react-i18next"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { mockBranches } from "../mocks/organization"
import { EmptyState } from "@/components/common/EmptyState"
import { ErrorState } from "@/components/common/ErrorState"
import { Link, useSearchParams } from "react-router"
import { Button } from "@/components/ui/button"

export default function BranchListPage() {
  const { t } = useTranslation()
  const [searchParams] = useSearchParams()

  const scenario = searchParams.get("scenario")
  const simulateError = scenario === "error"
  const branches = scenario === "empty" ? [] : mockBranches

  const [isLoading, setIsLoading] = useState(true)
  const [hasError, setHasError] = useState(false)
  const [attempt, setAttempt] = useState(0)

  const isEmpty = branches.length === 0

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
        title={t("organization.branches.title")}
        description={t("organization.branches.description")}
        actions={
          <Button asChild>
            <Link to="/organization/branches/new">
              {t("organization.branches.create.title")}
            </Link>
          </Button>
        }
      />

      <p className="text-sm text-muted-foreground">
        {t("organization.branches.mockNotice")}
      </p>

      {isLoading && <LoadingState />}
      {!isLoading && hasError && <ErrorState onRetry={retry} />}
      {!isLoading && !hasError && isEmpty && <EmptyState />}

      {!isLoading && !hasError && !isEmpty && (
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
    </div>
  )
}
