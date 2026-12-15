import { useEffect, useRef } from "react"
import { CircleCheck } from "lucide-react"
import { useTranslation } from "react-i18next"
import { PageHeader } from "@/components/layout/PageHeader"
import { Card, CardContent } from "@/components/ui/card"
import { useAuth } from "@/features/auth/hooks/useAuth"

export default function AccountPage() {
  const { t } = useTranslation()
  const { user, status } = useAuth()
  const heading = useRef(null)

  useEffect(() => {
    heading.current?.focus()
  }, [])

  if (!user) return null
  const fields = [
    ["signup.displayName", user.displayName],
    ["signup.email", user.email],
    ["account.userId", user.userId],
    ["account.status", t("account.active")],
  ]

  return (
    <div className="max-w-2xl [&:lang(ko)]:break-keep">
      <PageHeader
        title={<span ref={heading} tabIndex={-1} className="rounded-md">{t("account.title")}</span>}
        className="mb-6"
      />
      <Card>
        <CardContent className="max-sm:px-4">
          <p className="flex items-center gap-2 pb-4 text-sm font-medium text-success">
            <CircleCheck aria-hidden="true" className="size-5 shrink-0" />
            <span role="status">{t(status === "refreshing" ? "auth.renewing" : "account.verified")}</span>
          </p>
          <dl>
            {fields.map(([label, value]) => (
              <div key={label} className="grid gap-1 border-t py-4 last:pb-0 sm:grid-cols-[10rem_1fr] sm:gap-4">
                <dt className="text-sm leading-6 text-muted-foreground">{t(label)}</dt>
                <dd className="min-w-0 font-medium wrap-anywhere">{value}</dd>
              </div>
            ))}
          </dl>
        </CardContent>
      </Card>
    </div>
  )
}
