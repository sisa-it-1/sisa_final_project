import { useTranslation } from "react-i18next"
import { HealthCheckCard } from "@/features/health/components/HealthCheckCard"

export default function HomePage() {
  const { t } = useTranslation()

  return (
    <div className="w-full max-w-md">
      <h1 className="mb-6 text-center text-2xl font-bold tracking-tight">
        {t("health.description")}
      </h1>
      <HealthCheckCard />
    </div>
  )
}
