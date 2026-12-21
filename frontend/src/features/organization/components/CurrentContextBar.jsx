import { ArrowLeftRight, Building2, ChevronDown, RotateCcw, Store, UserRound } from "lucide-react"
import { Popover } from "radix-ui"
import { useTranslation } from "react-i18next"
import { Link } from "react-router"
import { Button } from "@/components/ui/button"
import { cn } from "@/lib/utils"
import { tenantRoleLabelKey } from "../lib/currentContext"

const BADGE = "inline-flex max-w-full shrink-0 items-center rounded-full px-2.5 py-0.5 text-xs font-medium whitespace-nowrap"

export function CurrentUserName({ name, className }) {
  const { t } = useTranslation()
  if (!name) return null
  return (
    <p className={cn("flex min-w-0 items-center gap-1.5 text-sm font-medium", className)}>
      <UserRound aria-hidden="true" className="size-4 shrink-0 text-muted-foreground" />
      <span className="sr-only">{t("layout.context.user")}: </span>
      <span className="min-w-0 wrap-anywhere sm:truncate" title={name}>{name}</span>
    </p>
  )
}

function RetryButton({ onRetry }) {
  const { t } = useTranslation()
  if (!onRetry) return null
  return (
    <Button type="button" variant="ghost" size="sm" onClick={onRetry}>
      <RotateCcw aria-hidden="true" />
      {t("common.retry")}
    </Button>
  )
}

function BranchSummary({ branches, onRetry }) {
  const { t } = useTranslation()
  if (branches.state === "idle") return null
  if (branches.state === "loading") {
    return <span className="text-xs text-muted-foreground">{t("layout.context.branchesLoading")}</span>
  }
  if (branches.state === "error") {
    return (
      <span role="alert" className="inline-flex flex-wrap items-center gap-1 text-xs text-destructive">
        {t("layout.context.branchesError")}
        <RetryButton onRetry={onRetry} />
      </span>
    )
  }

  const managed = branches.coverage === "managed"
  const total = branches.names.length
  if (total === 0) {
    return (
      <span className="text-xs text-muted-foreground">
        {t(managed ? "layout.context.branchesManagedNone" : "layout.context.branchesNone")}
      </span>
    )
  }

  const summary = t(managed ? "layout.context.branchesManaged" : "layout.context.branchesMember", { total })
  return (
    <Popover.Root>
      <Popover.Trigger asChild>
        <Button type="button" variant="ghost" size="sm" className="h-8 max-md:h-11"
          aria-label={`${summary} — ${t("layout.context.showBranches")}`}>
          <Store aria-hidden="true" />
          {summary}
          <ChevronDown aria-hidden="true" />
        </Button>
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Content align="start" sideOffset={6} collisionPadding={8}
          className="z-50 w-72 max-w-[calc(100vw-1rem)] rounded-lg border bg-card p-4 text-card-foreground shadow-lg">
          <p className="text-sm font-semibold">
            {t(managed ? "layout.context.branchListManaged" : "layout.context.branchListMember")}
          </p>
          <ul className="mt-2 max-h-56 space-y-1 overflow-y-auto text-sm">
            {branches.names.map((name, index) => (
              <li key={`${index}-${name}`} className="wrap-anywhere">{name}</li>
            ))}
          </ul>
          <p className="mt-3 border-t pt-3 text-xs text-muted-foreground">
            {t(managed ? "layout.context.managedNote" : "layout.context.branchRoleUnknown")}
          </p>
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  )
}

export function CurrentContextBar({ context, className }) {
  const { t } = useTranslation()
  const { tenant, branches } = context
  const retry = context.canRetry ? context.retry : undefined

  let title
  let details = null
  if (tenant.state === "none") {
    title = <span className="text-muted-foreground">{t("layout.context.noTenant")}</span>
    details = <span className="text-xs text-muted-foreground">{t("layout.context.noTenantHint")}</span>
  } else if (tenant.state === "loading") {
    title = <span role="status" className="text-muted-foreground">{t("layout.context.loading")}</span>
  } else if (tenant.state === "error") {
    title = <span role="alert" className="text-destructive">{t("layout.context.tenantError")}</span>
    details = <RetryButton onRetry={retry} />
  } else if (tenant.state === "missing") {
    title = <span role="alert" className="text-destructive">{t("layout.context.tenantMissing")}</span>
  } else {
    // 狭い画面では省略せず折り返して会社名をすべて表示する。広い画面では1行に収め、title で全体を確認できる
    title = <span className="block min-w-0 wrap-anywhere lg:truncate" title={tenant.name}>{tenant.name}</span>
    details = (
      <>
        <span className={cn(BADGE, tenant.role === "HQ_ADMIN" ? "bg-primary/10 text-primary" : "bg-muted text-muted-foreground")}>
          <span className="sr-only">{t("layout.context.roleLabel")}: </span>
          {t(tenantRoleLabelKey(tenant.role))}
        </span>
        <BranchSummary branches={branches} onRetry={retry} />
      </>
    )
  }

  const selected = tenant.state !== "none"
  return (
    <section aria-label={t("layout.context.label")}
      className={cn("flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1", className)}>
      <Building2 aria-hidden="true" className="size-5 shrink-0 text-primary max-sm:hidden" />
      <div className="min-w-0 flex-1">
        <p className="text-xs text-muted-foreground">{t("layout.context.currentTenant")}</p>
        <p className="min-w-0 font-semibold">{title}</p>
        {details && <div className="mt-0.5 flex min-w-0 flex-wrap items-center gap-2">{details}</div>}
      </div>
      <Button asChild variant={selected ? "outline" : "default"} size="sm" className="max-md:h-11">
        <Link to="/tenants/select">
          <ArrowLeftRight aria-hidden="true" />
          {t(selected ? "layout.context.switchTenant" : "layout.context.selectTenant")}
        </Link>
      </Button>
      {/* 狭い画面ではヘッダー右側のユーザー名を隠し、ここに表示する */}
      <CurrentUserName name={context.userName} className="basis-full sm:hidden" />
    </section>
  )
}
