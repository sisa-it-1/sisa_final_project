import { Inbox } from "lucide-react"
import { useTranslation } from "react-i18next"

export function EmptyState({ title, description, action }) {
  const { t } = useTranslation()

  return (
    <div className="grid justify-items-center gap-3 p-6 text-center wrap-anywhere">
      <Inbox aria-hidden="true" className="size-7 text-muted-foreground" />
      <div>
        <p className="font-semibold">{title ?? t("common.empty.title")}</p>
        <p className="mt-1 text-sm text-muted-foreground">
          {description ?? t("common.empty.description")}
        </p>
      </div>
      {action}
    </div>
  )
}
