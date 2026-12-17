import { ArrowRight } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link } from "react-router"
import { LoadingState } from "@/components/common/LoadingState"
import { Button } from "@/components/ui/button"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { HealthCheckCard } from "@/features/health/components/HealthCheckCard"

export default function HomePage() {
  const { t } = useTranslation()
  const { status, user, notice } = useAuth()
  const authenticated = Boolean(user)

  return (
    <div className="w-full max-w-md">
      <h1 className="mb-6 text-center text-2xl font-bold tracking-tight">
        {t("health.description")}
      </h1>
      <HealthCheckCard />
      {status === "unavailable" ? (
        <p role="alert" className="mt-4 text-sm">{t(notice)}</p>
      ) : status === "initializing" || (status === "refreshing" && !user) ? (
        <LoadingState message={t(status === "initializing" ? "auth.restoring" : "auth.renewing")} />
      ) : (
        <HomeLinks authenticated={authenticated} />
      )}
    </div>
  )
}

function HomeLinks({ authenticated }) {
  const { t } = useTranslation()
  return (
    <>
      <Button asChild className="mt-4 h-11 w-full">
        <Link to={authenticated ? "/app" : "/login"}>
          {t(authenticated ? "account.title" : "login.title")}
          <ArrowRight aria-hidden="true" />
        </Link>
      </Button>
      {!authenticated && (
        <>
          <Button asChild variant="link" className="mt-2 h-11 w-full">
            <Link to="/signup">
              {t("signup.title")}
              <ArrowRight aria-hidden="true" />
            </Link>
          </Button>
          <Button asChild variant="link" className="h-11 w-full">
            <Link to="/verify-email">
              {t("verifyEmail.title")}
              <ArrowRight aria-hidden="true" />
            </Link>
          </Button>
        </>
      )}
    </>
  )
}
