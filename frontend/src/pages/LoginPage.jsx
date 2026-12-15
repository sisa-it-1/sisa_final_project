import { useEffect, useRef } from "react"
import { useTranslation } from "react-i18next"
import { Link, useLocation } from "react-router"
import { AuthLayout } from "@/components/layout/AuthLayout"
import { Button } from "@/components/ui/button"
import { LoginForm } from "@/features/auth/components/LoginForm"
import { useAuth } from "@/features/auth/hooks/useAuth"

export default function LoginPage() {
  const { t } = useTranslation()
  const { notice: reason, detail, seconds } = useAuth()
  const { state } = useLocation()
  const notice = useRef(null)
  const message = reason ?? (state?.loginRequired ? "auth.required" : null)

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
          tabIndex={-1}
          className="mb-5 rounded-md bg-accent p-3 text-sm leading-6 text-accent-foreground [&:lang(ko)]:break-keep"
        >
          {t(message)}
          {detail && !seconds && <span className="block">{t(detail)}</span>}
          {seconds && <span className="block">{t("signup.wait", { seconds })}</span>}
        </p>
      )}
      <LoginForm />
    </AuthLayout>
  )
}
