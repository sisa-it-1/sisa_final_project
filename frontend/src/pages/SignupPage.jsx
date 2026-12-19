import { useEffect, useRef, useState } from "react"
import { Link } from "react-router"
import { useTranslation } from "react-i18next"
import { CircleCheck } from "lucide-react"
import { AuthLayout } from "@/components/layout/AuthLayout"
import { Button } from "@/components/ui/button"
import { GoogleAuthSection } from "@/features/auth/components/GoogleAuthSection"
import { useGoogleAuth } from "@/features/auth/hooks/useGoogleAuth"
import { SignupForm } from "@/features/auth/components/SignupForm"

export default function SignupPage() {
  const { t } = useTranslation()
  const [delivery, setDelivery] = useState(null)
  const google = useGoogleAuth(!delivery)
  const heading = useRef(null)

  useEffect(() => {
    if (delivery) heading.current?.focus()
  }, [delivery])

  return (
    <AuthLayout
      title={delivery ? (
        <span ref={heading} tabIndex={-1} className="block rounded-md [&:lang(ko)]:break-keep">
          {t("signup.complete")}
        </span>
      ) : t("signup.title")}
      description={t(delivery ? "signup.verification" : "signup.description")}
      actions={
        <>
          {delivery && (
            <Button asChild className="min-h-11 w-full text-center whitespace-normal">
              <Link to="/verify-email">{t("verifyEmail.continue")}</Link>
            </Button>
          )}
          <Button asChild variant="link" className="h-11">
            <Link to="/login">{t("login.title")}</Link>
          </Button>
          <Button asChild variant="link" className="h-11">
            <Link to="/">{t("signup.home")}</Link>
          </Button>
        </>
      }
    >
      {delivery ? (
        <div className="flex items-start gap-3 rounded-lg bg-muted p-4">
          <CircleCheck aria-hidden="true" className="mt-0.5 size-5 shrink-0 text-primary" />
          <p className="text-sm leading-6 [&:lang(ko)]:break-keep">
            {t(`signup.delivery.${delivery}`)}
          </p>
        </div>
      ) : (
        <>
          <SignupForm
            onSuccess={setDelivery}
            blocked={google.blocked}
            onBusy={google.setLocalBusy}
            onNavigate={google.onNavigate}
          />
          <GoogleAuthSection {...google.section} signup />
        </>
      )}
    </AuthLayout>
  )
}
