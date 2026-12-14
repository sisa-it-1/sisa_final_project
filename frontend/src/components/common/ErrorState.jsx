import { CircleAlert } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"

export function ErrorState({ title, message, onRetry, retryLabel, retrying = false }) {
  const { t } = useTranslation()

  return (
    <div className="grid justify-items-center gap-3 p-6 text-center wrap-anywhere">
      <CircleAlert aria-hidden="true" className="size-7 text-destructive" />
      <div role="alert">
        <p className="font-semibold">{title ?? t("common.error.title")}</p>
        <p className="mt-1 text-sm text-muted-foreground">
          {typeof message === "string" ? message : t("common.error.description")}
        </p>
      </div>
      {onRetry && (
        <Button type="button" disabled={retrying} onClick={() => onRetry()}>
          {retryLabel ?? t("common.retry")}
        </Button>
      )}
    </div>
  )
}
