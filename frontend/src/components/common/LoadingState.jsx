import { LoaderCircle } from "lucide-react"
import { useTranslation } from "react-i18next"
import { cn } from "@/lib/utils"

export function LoadingState({ message, className }) {
  const { t } = useTranslation()

  return (
    <div
      role="status"
      className={cn("flex items-center justify-center gap-2 p-6 text-sm text-muted-foreground", className)}
    >
      <LoaderCircle aria-hidden="true" className="size-5 shrink-0 motion-safe:animate-spin" />
      <span className="wrap-anywhere">{message ?? t("common.loading")}</span>
    </div>
  )
}
