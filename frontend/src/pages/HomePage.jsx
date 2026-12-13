import { useTranslation } from "react-i18next"
import { Link2 } from "lucide-react"
import { LanguageSwitcher } from "@/components/common/LanguageSwitcher"
import { HealthCheckCard } from "@/features/health/components/HealthCheckCard"

export default function HomePage() {
  const { t } = useTranslation()

  return (
    <main className="relative grid min-h-svh place-items-center bg-background px-4 py-20">
      <LanguageSwitcher className="absolute top-4 right-4 sm:top-6 sm:right-6" />
      <div className="w-full max-w-md">
        <div className="mb-6 text-center">
          <h1 className="flex items-center justify-center gap-2 text-2xl font-bold tracking-tight">
            <span className="rounded-lg bg-primary p-2 text-primary-foreground">
              <Link2 aria-hidden="true" className="size-5 -rotate-45" />
            </span>
            Tsunagu-Work
          </h1>
          <p className="mt-3 text-sm text-muted-foreground">{t("health.description")}</p>
        </div>

        <HealthCheckCard />
      </div>
    </main>
  )
}
