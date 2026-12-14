import { ArrowRight } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link } from "react-router"
import { Button } from "@/components/ui/button"
import { HealthCheckCard } from "@/features/health/components/HealthCheckCard"

export default function HomePage() {
  const { t } = useTranslation()

  return (
    <div className="w-full max-w-md">
      <h1 className="mb-6 text-center text-2xl font-bold tracking-tight">
        {t("health.description")}
      </h1>
      <HealthCheckCard />
      <Button asChild variant="link" className="mt-4 h-11 w-full">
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
    </div>
  )
}
