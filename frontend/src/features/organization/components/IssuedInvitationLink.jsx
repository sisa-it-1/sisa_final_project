import { CircleCheck, Clock, Copy } from "lucide-react"
import { useId } from "react"
import { useTranslation } from "react-i18next"
import { formatDateTime } from "@/lib/formatDateTime.js"
import { Button } from "@/components/ui/button"

// 発行直後の招待リンク。一覧 API は招待リンクを返さないため、ここでだけコピーできる
// issued は { url, expiresAt, email }。コピーは onCopy に任せ、ここでは招待を発行し直さない
export default function IssuedInvitationLink({ issued, linkInputRef, onCopy, onClose }) {
  const { t, i18n } = useTranslation()
  const linkId = useId()
  const expiry = formatDateTime(issued.expiresAt, i18n.resolvedLanguage, "UTC")

  return (
    <section
      aria-labelledby={`${linkId}-title`}
      className="space-y-4 rounded-xl border border-primary/40 bg-card p-4 sm:p-6"
    >
      <div className="flex items-start gap-3">
        <CircleCheck aria-hidden="true" className="mt-0.5 size-5 shrink-0 text-primary" />
        <div className="min-w-0 space-y-1">
          <h2 id={`${linkId}-title`} className="font-semibold">
            {t("organization.invitations.issued.title")}
          </h2>
          <p className="text-sm text-muted-foreground wrap-anywhere">
            {t("organization.invitations.issued.recipient", { email: issued.email })}
          </p>
        </div>
      </div>

      <div className="grid gap-2">
        <label htmlFor={`${linkId}-url`} className="text-sm font-medium">
          {t("organization.invitations.issued.link")}
        </label>
        <div className="flex flex-col gap-2 sm:flex-row">
          <input
            id={`${linkId}-url`}
            ref={linkInputRef}
            className="h-11 min-w-0 flex-1 rounded-md border bg-background px-3 text-sm"
            readOnly
            value={issued.url}
            onFocus={event => event.target.select()}
          />
          <Button type="button" className="h-11" onClick={onCopy}>
            <Copy aria-hidden="true" />
            {t("organization.invitations.issued.copy")}
          </Button>
        </div>
      </div>

      <dl className="flex items-start gap-2 text-sm">
        <Clock aria-hidden="true" className="mt-0.5 size-4 shrink-0 text-muted-foreground" />
        <div>
          <dt className="text-xs text-muted-foreground">{t("organization.invitations.expiresAt")}</dt>
          <dd className="wrap-anywhere">
            {expiry ? `${expiry} UTC` : t("common.dateUnavailable")}
          </dd>
        </div>
      </dl>

      <div className="space-y-1 rounded-md bg-muted/60 p-3 text-sm">
        <p className="font-medium">{t("organization.invitations.issued.howToTitle")}</p>
        <ol className="list-decimal space-y-1 pl-5">
          <li>{t("organization.invitations.issued.howTo.share")}</li>
          <li>{t("organization.invitations.issued.howTo.signIn")}</li>
          <li>{t("organization.invitations.issued.howTo.noAccount")}</li>
        </ol>
        <p className="pt-1 text-muted-foreground">{t("organization.invitations.issued.onceNotice")}</p>
      </div>

      <Button type="button" variant="outline" onClick={onClose}>
        {t("organization.invitations.issued.close")}
      </Button>
    </section>
  )
}
