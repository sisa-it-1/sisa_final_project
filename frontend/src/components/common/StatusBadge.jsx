import { CircleHelp, Clock, TriangleAlert } from "lucide-react"
import { useTranslation } from "react-i18next"
import { cn } from "@/lib/utils"
import { statusBadgeModel } from "@/lib/workStatus.js"

// 色だけに頼らず、文言でも状態を識別できるようにする
const TONE_CLASSES = {
  blue: "border-blue-200 bg-blue-50 text-blue-800",
  amber: "border-amber-300 bg-amber-50 text-amber-900",
  green: "border-green-200 bg-green-50 text-green-800",
  red: "border-red-200 bg-red-50 text-red-800",
  gray: "border-slate-300 bg-slate-100 text-slate-700",
  neutral: "border-slate-300 bg-background text-muted-foreground",
}

const BASE = "inline-flex max-w-full shrink-0 items-center gap-1 rounded-full border px-2.5 py-0.5 text-xs font-semibold whitespace-nowrap"

export function StatusBadge({ domain, status, className }) {
  const { t } = useTranslation()
  const model = statusBadgeModel(domain, status)
  return (
    <span className={cn(BASE, TONE_CLASSES[model.tone], className)} data-tone={model.tone}>
      {!model.known && <CircleHelp aria-hidden="true" className="size-3.5" />}
      {t(model.labelKey)}
    </span>
  )
}

// 期限超過・期限間近は業務ステータスとは別の補助バッジで表示する
export function DeadlineBadge({ state, className }) {
  const { t } = useTranslation()
  if (state === "overdue") {
    return (
      <span className={cn(BASE, "border-red-700 bg-red-700 text-white", className)} data-deadline="overdue">
        <TriangleAlert aria-hidden="true" className="size-3.5" />
        {t("task.assignment.overdue")}
      </span>
    )
  }
  if (state === "dueSoon") {
    return (
      <span className={cn(BASE, "border-amber-400 bg-amber-100 text-amber-900", className)} data-deadline="dueSoon">
        <Clock aria-hidden="true" className="size-3.5" />
        {t("task.assignment.dueSoon")}
      </span>
    )
  }
  return null
}
