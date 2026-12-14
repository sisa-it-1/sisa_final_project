import { useEffect, useRef, useState } from "react"
import { CircleCheck } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link } from "react-router"
import { AuthLayout } from "@/components/layout/AuthLayout"
import { Button } from "@/components/ui/button"
import { VerifyEmailForm } from "@/features/auth/components/VerifyEmailForm"

export default function VerifyEmailPage() {
  const { t } = useTranslation()
  const [verified, setVerified] = useState(false)
  const heading = useRef(null)

  useEffect(() => {
    if (verified) heading.current?.focus()
  }, [verified])

  return (
    <AuthLayout
      title={verified ? (
        <span ref={heading} tabIndex={-1} className="block rounded-md [&:lang(ko)]:break-keep">
          {t("verifyEmail.complete")}
        </span>
      ) : t("verifyEmail.title")}
      description={!verified && (
        <span className="[&:lang(ko)]:break-keep">{t("verifyEmail.description")}</span>
      )}
      actions={
        <>
          {verified && (
            <Button asChild className="min-h-11 w-full text-center whitespace-normal">
              <Link to="/login">{t("login.continue")}</Link>
            </Button>
          )}
          <Button asChild variant="link" className="h-11">
            <Link to="/">{t("signup.home")}</Link>
          </Button>
        </>
      }
    >
      {verified ? (
        <div className="flex items-start gap-3 rounded-lg bg-muted p-4">
          <CircleCheck aria-hidden="true" className="mt-0.5 size-5 shrink-0 text-primary" />
          <p className="text-sm leading-6 [&:lang(ko)]:break-keep">{t("verifyEmail.active")}</p>
        </div>
      ) : (
        <VerifyEmailForm onSuccess={() => setVerified(true)} />
      )}
    </AuthLayout>
  )
}
