import { ArrowLeft } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link } from "react-router"
import { LanguageSwitcher } from "@/components/common/LanguageSwitcher"
import { Button } from "@/components/ui/button"

export default function NotFoundPage() {
  const { t } = useTranslation()

  return (
    <main className="relative grid min-h-svh place-items-center bg-background px-4 py-20">
      <LanguageSwitcher className="absolute top-4 right-4 sm:top-6 sm:right-6" />
      <div className="max-w-md text-center">
        <p className="text-6xl font-bold tracking-tight sm:text-7xl">404</p>
        <h1 className="mt-6 text-2xl font-semibold text-balance [&:lang(ko)]:break-keep">
          {t("notFound.title")}
        </h1>
        <p className="mx-auto mt-3 max-w-[15em] text-sm leading-6 text-muted-foreground sm:max-w-none [&:lang(ko)]:break-keep">
          {t("notFound.description")}
        </p>
        <Button asChild size="lg" className="mt-6 h-11">
          <Link to="/">
            <ArrowLeft aria-hidden="true" />
            {t("notFound.home")}
          </Link>
        </Button>
      </div>
    </main>
  )
}
