import { ArrowLeft } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link } from "react-router"
import { Button } from "@/components/ui/button"

export default function NotFoundPage() {
  const { t } = useTranslation()

  return (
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
  )
}
