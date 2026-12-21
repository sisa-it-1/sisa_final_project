import { useEffect, useRef } from "react"
import { CircleAlert, CircleCheck, Info } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link, useLocation } from "react-router"
import { AuthLayout } from "@/components/layout/AuthLayout"
import { Button } from "@/components/ui/button"
import { GoogleAuthSection } from "@/features/auth/components/GoogleAuthSection"
import { useGoogleAuth } from "@/features/auth/hooks/useGoogleAuth"
import { LoginForm } from "@/features/auth/components/LoginForm"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { cn } from "@/lib/utils"

export default function LoginPage() {
  const { t } = useTranslation()
  const { notice: reason, logoutNotice, detail, seconds } = useAuth()
  const google = useGoogleAuth()
  const { state } = useLocation()
  const notice = useRef(null)
  const message = logoutNotice ?? reason ?? (state?.loginRequired ? "auth.required" : null)
  const success = logoutNotice === "auth.loggedOut" || logoutNotice === "auth.recovered"
  const warning = logoutNotice && !success && logoutNotice !== "auth.sessionEndedElsewhere"
  const Icon = success ? CircleCheck : warning ? CircleAlert : Info
  // Generic rate limit and server errors may suggest retrying a logout.
  const showDetail = detail && !seconds && (!logoutNotice || detail === "errors.security.accessDenied")

  useEffect(() => {
    if (message) notice.current?.focus()
  }, [message])

  return (
    <AuthLayout
      title={t("login.title")}
      description={
        <span className="[&:lang(ko)]:break-keep">{t("login.description")}</span>
      }
      actions={
        <>
          <Button asChild variant="outline" className="min-h-11 w-full whitespace-normal">
            <Link to="/signup">{t("login.createAccount")}</Link>
          </Button>
          <Button asChild variant="link" className="h-11">
            <Link to="/verify-email">{t("verifyEmail.title")}</Link>
          </Button>
          <Button asChild variant="link" className="h-11">
            <Link to="/">{t("signup.home")}</Link>
          </Button>
        </>
      }
    >
      {message && (
        <p
          ref={notice}
          role="status"
          aria-live={logoutNotice ? "off" : undefined}
          tabIndex={-1}
          className={cn(
            "mb-5 flex gap-2 rounded-md p-3 text-sm leading-6 wrap-anywhere [&:lang(ko)]:break-keep",
            success ? "bg-success/10 text-success" : warning ? "bg-warning/10 text-warning" :
              "bg-accent text-accent-foreground"
          )}
        >
          <Icon aria-hidden="true" className="mt-0.5 size-5 shrink-0" />
          <span className="min-w-0">
            {t(message)}
            {showDetail && <span className="block">{t(detail)}</span>}
            {seconds && <span className="block">{t(logoutNotice ? "auth.logoutWait" : "signup.wait", { seconds })}</span>}
          </span>
        </p>
      )}
      <LoginForm blocked={google.blocked} onBusy={google.setLocalBusy} onNavigate={google.onNavigate} />
      <GoogleAuthSection {...google.section} />
    </AuthLayout>
  )
}
