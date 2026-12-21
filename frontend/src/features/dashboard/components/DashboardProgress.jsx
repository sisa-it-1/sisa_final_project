import { ArrowRight, ChevronRight } from "lucide-react"
import { Link } from "react-router"
import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"
import { cn } from "@/lib/utils"
import { statusBadgeModel } from "@/lib/workStatus.js"
import { DASHBOARD_STATUS_FIELDS, formatCompletionRate } from "../lib/dashboardApiContract.js"
import { DASHBOARD_FIELD_STATUS, statusShares } from "../lib/dashboardSummary.js"

// Fill colors follow the shared assignment status tones (StatusBadge). Colors are never the only
// signal: every segment has a text label and an exact count next to it.
const TONE_FILL = {
  blue: "bg-blue-500",
  amber: "bg-amber-400",
  green: "bg-green-600",
  red: "bg-red-500",
  gray: "bg-slate-300",
  neutral: "bg-slate-200",
}

function toneOf(field) {
  return statusBadgeModel("assignment", DASHBOARD_FIELD_STATUS[field]).tone
}

function StatusDot({ field }) {
  return <span aria-hidden="true" data-tone={toneOf(field)}
    className={cn("inline-block size-2.5 shrink-0 rounded-full", TONE_FILL[toneOf(field)])} />
}

function CompletionBar({ rate, label, valueText, className }) {
  return (
    <div role="progressbar" aria-label={label} aria-valuemin={0} aria-valuemax={100} aria-valuenow={rate}
      aria-valuetext={valueText} className={cn("h-2 overflow-hidden rounded-full bg-muted", className)}>
      <div className="h-full rounded-full bg-primary" style={{ width: `${rate}%` }} />
    </div>
  )
}

// Decorative: the breakdown list next to it carries the same numbers as text.
function StatusShareBar({ counts }) {
  const shares = statusShares(counts).filter(share => share.count > 0)
  return (
    <div aria-hidden="true" className="flex h-2 overflow-hidden rounded-full bg-muted">
      {shares.map(share => (
        <div key={share.field} className={TONE_FILL[toneOf(share.field)]} style={{ width: `${share.percent}%` }} />
      ))}
    </div>
  )
}

const SCOPE_KEYS = {
  all: "dashboard.summary.scopeHq",
  unscoped: "dashboard.summary.scopeMember",
}

// Totals of the branches returned by the API for this user and company. For a MEMBER this is the
// visible scope, not the whole company.
export function DashboardSummary({ summary, roleMode }) {
  const { t, i18n } = useTranslation()
  const rate = formatCompletionRate(summary.completionRate, i18n.language)
  return (
    <section aria-labelledby="dashboard-summary-title" className="rounded-lg border bg-card p-4 sm:p-6">
      <div className="min-w-0 wrap-anywhere">
        <h2 id="dashboard-summary-title" className="text-lg font-semibold">{t("dashboard.summary.title")}</h2>
        <p className="mt-1 text-sm text-muted-foreground">
          {t(SCOPE_KEYS[roleMode] ?? "dashboard.summary.scopeUnknown", { branches: summary.branchCount })}
        </p>
      </div>

      <div className="mt-5 grid gap-6 lg:grid-cols-[minmax(0,18rem)_minmax(0,1fr)]">
        <div className="grid content-start gap-3">
          <div className="flex items-baseline justify-between gap-3">
            <span className="text-sm text-muted-foreground">{t("dashboard.summary.completionRate")}</span>
            <span className="text-3xl font-bold tabular-nums">{rate}</span>
          </div>
          <CompletionBar rate={summary.completionRate} label={t("dashboard.summary.completionRate")} valueText={rate} />
          <p className="text-xs leading-5 text-muted-foreground">
            {t("dashboard.completionRateHelp")} {t("dashboard.summary.rateNote")}
          </p>
        </div>

        <div className="grid content-start gap-3">
          <dl className="grid grid-cols-2 gap-2 sm:grid-cols-3">
            <div className="rounded-md border bg-muted/40 p-3">
              <dt className="text-xs text-muted-foreground">{t("dashboard.total")}</dt>
              <dd className="text-2xl font-bold tabular-nums">{summary.totalCount}</dd>
            </div>
            {DASHBOARD_STATUS_FIELDS.map(field => (
              <div key={field} className="rounded-md border p-3">
                <dt className="flex items-center gap-1.5 text-xs text-muted-foreground">
                  <StatusDot field={field} />
                  {t(`dashboard.status.${field}`)}
                </dt>
                <dd className="text-2xl font-semibold tabular-nums">{summary[field]}</dd>
              </div>
            ))}
          </dl>
          <StatusShareBar counts={summary} />
        </div>
      </div>
    </section>
  )
}

function ActionLink({ to, branchName, tone, children }) {
  return (
    <Link to={to} className="flex min-h-9 items-center gap-2 rounded-md px-2 py-1.5 text-sm font-medium text-primary
      hover:bg-accent focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none">
      {tone && <span aria-hidden="true" className={cn("inline-block size-2.5 shrink-0 rounded-full", TONE_FILL[tone])} />}
      <span className="min-w-0 flex-1 wrap-anywhere">
        <span className="sr-only">{branchName}: </span>
        {children}
      </span>
      <ChevronRight aria-hidden="true" className="size-4 shrink-0" />
    </Link>
  )
}

export function DashboardBranchCard({ branch, links }) {
  const { t, i18n } = useTranslation()
  const rate = formatCompletionRate(branch.completionRate, i18n.language)
  const titleId = `dashboard-branch-${branch.branchId}`
  const needsAction = links.rejected || links.inReview || links.reviewQueue
  return (
    <article aria-labelledby={titleId} className="flex h-full min-w-0 flex-col gap-4 rounded-lg border bg-card p-4">
      <header className="flex items-start justify-between gap-3">
        <h3 id={titleId} className="min-w-0 font-semibold wrap-anywhere">{branch.branchName}</h3>
        <p className="shrink-0 text-sm text-muted-foreground">
          {t("dashboard.total")} <strong className="text-foreground tabular-nums">{branch.totalCount}</strong>
        </p>
      </header>

      <div className="grid gap-2">
        <div className="flex items-baseline justify-between gap-2">
          <span className="text-sm text-muted-foreground">{t("dashboard.completionRate")}</span>
          <span className="text-2xl font-bold tabular-nums">{rate}</span>
        </div>
        <CompletionBar rate={branch.completionRate} valueText={rate}
          label={t("dashboard.branchCard.completionRateOf", { branch: branch.branchName })} />
      </div>

      <div className="grid gap-2">
        <StatusShareBar counts={branch} />
        <dl className="grid grid-cols-2 gap-x-4 gap-y-1 text-sm">
          {DASHBOARD_STATUS_FIELDS.map(field => (
            <div key={field} className="flex min-w-0 items-center justify-between gap-2">
              <dt className="flex min-w-0 items-center gap-1.5 text-muted-foreground">
                <StatusDot field={field} />
                <span className="wrap-anywhere">{t(`dashboard.status.${field}`)}</span>
              </dt>
              <dd className="tabular-nums">{branch[field]}</dd>
            </div>
          ))}
        </dl>
      </div>

      {needsAction && (
        <div className="rounded-md bg-muted/50 p-2">
          <p className="px-2 pt-1 text-xs font-medium text-muted-foreground">{t("dashboard.branchCard.actionNeeded")}</p>
          <ul className="mt-1 grid gap-0.5">
            {links.rejected && (
              <li>
                <ActionLink to={links.rejected} branchName={branch.branchName} tone={toneOf("rejectedCount")}>
                  {t("dashboard.actions.viewRejected", { n: branch.rejectedCount })}
                </ActionLink>
              </li>
            )}
            {links.inReview && (
              <li>
                <ActionLink to={links.inReview} branchName={branch.branchName} tone={toneOf("inReviewCount")}>
                  {t("dashboard.actions.viewInReview", { n: branch.inReviewCount })}
                </ActionLink>
              </li>
            )}
            {links.reviewQueue && (
              <li>
                <ActionLink to={links.reviewQueue} branchName={branch.branchName}>
                  {t("dashboard.actions.viewReviewQueue")}
                </ActionLink>
              </li>
            )}
          </ul>
        </div>
      )}

      <div className="mt-auto border-t pt-3">
        <Button asChild variant="outline" className="w-full">
          <Link to={links.assignments}>
            <span className="sr-only">{branch.branchName}: </span>
            {t("dashboard.actions.viewAssignments")}
            <ArrowRight aria-hidden="true" />
          </Link>
        </Button>
      </div>
    </article>
  )
}
