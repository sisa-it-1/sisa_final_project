import { ArrowRight } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link } from "react-router"
import { Button } from "@/components/ui/button"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { HealthCheckCard } from "@/features/health/components/HealthCheckCard"

export default function HomePage() {
  const { t } = useTranslation()
  const { status } = useAuth()
  const authenticated = status === "authenticated"

  return (
    <div className="w-full max-w-md">
      <h1 className="mb-6 text-center text-2xl font-bold tracking-tight">
        {t("health.description")}
      </h1>
      <HealthCheckCard />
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
    </div>
  )
}
