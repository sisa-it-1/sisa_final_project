import { CheckCheck, Circle } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"
import { cn } from "@/lib/utils"
import { formatNotificationTime } from "../lib/notificationApiContract.js"

export function NotificationItem({ item, flow, busy, onMarkRead }) {
  const { t, i18n } = useTranslation()
  const unread = item.readAt === null
  const mine = flow.id === item.id
  const working = mine && (flow.phase === "writing" || flow.phase === "reloading")
  const rejection = flow.rejection?.id === item.id ? flow.rejection : null

  return (
    <li className={cn("grid gap-3 rounded-lg border bg-card p-4", unread && "border-primary/40")}>
      <div className="flex flex-wrap items-center gap-2 text-sm">
        <span className={cn("inline-flex items-center gap-1 font-semibold", unread ? "text-primary" : "text-muted-foreground")}>
          {unread
            ? <Circle aria-hidden="true" className="size-3 fill-current" />
            : <CheckCheck aria-hidden="true" className="size-4" />}
          {t(unread ? "notification.status.unread" : "notification.status.read")}
        </span>
        <span className="text-muted-foreground">{t(`notification.eventTypes.${item.eventType}`)}</span>
      </div>

      {/* The backend message is rendered as plain text only. */}
      <p className={cn("whitespace-pre-wrap wrap-anywhere", unread && "font-semibold")}>{item.message}</p>

      <dl className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-muted-foreground">
        <div className="flex gap-1">
          <dt>{t("notification.createdAt")}</dt>
          <dd><time dateTime={item.createdAt}>{formatNotificationTime(item.createdAt, i18n.resolvedLanguage) ?? t("common.dateUnavailable")}</time></dd>
        </div>
        {item.readAt !== null && (
          <div className="flex gap-1">
            <dt>{t("notification.readAt")}</dt>
            <dd><time dateTime={item.readAt}>{formatNotificationTime(item.readAt, i18n.resolvedLanguage) ?? t("common.dateUnavailable")}</time></dd>
          </div>
        )}
      </dl>

      {rejection && <p role="alert" className="text-sm text-destructive">{t(rejection.errorKey)}</p>}
      {unread && (
        <div>
          <Button type="button" variant="outline" disabled={busy}
            onClick={() => onMarkRead(item.id)}>
            {t(working ? "notification.actions.marking" : "notification.actions.markRead")}
          </Button>
        </div>
      )}
    </li>
  )
}
