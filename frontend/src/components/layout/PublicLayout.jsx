import { useTranslation } from "react-i18next"
import { Link, Outlet, useMatch } from "react-router"
import { LanguageSwitcher } from "@/components/common/LanguageSwitcher"
import { BrandLogo } from "./BrandLogo"

export function PublicLayout() {
  const { t } = useTranslation()
  const isHome = useMatch("/")
  const skipLink = (
    <a
      href="#main-content"
      className="sr-only focus:not-sr-only focus:absolute focus:top-4 focus:left-4 focus:z-10 focus:rounded-md focus:bg-card focus:px-4 focus:py-3 focus:text-primary"
      onClick={event => {
        event.preventDefault()
        document.getElementById("main-content").focus()
      }}
    >
      {t("layout.skipToContent")}
    </a>
  )

  if (isHome) {
    return (
      <>
        {skipLink}
        <Outlet />
      </>
    )
  }

  return (
    <div className="flex min-h-svh flex-col bg-background">
      {skipLink}
      <header className="border-b bg-card">
        <div className="mx-auto flex max-w-7xl flex-wrap items-center justify-center gap-2 px-4 py-3 min-[375px]:justify-between sm:px-6 lg:px-8">
          <Link to="/" aria-label={t("layout.home")} className="inline-flex min-h-11 items-center rounded-lg">
            <BrandLogo />
          </Link>
          <LanguageSwitcher />
        </div>
      </header>

      <main id="main-content" tabIndex={-1} className="flex flex-1 flex-col items-center justify-center px-4 py-8 focus-visible:-outline-offset-2 sm:px-6 sm:py-12 lg:px-8">
        <Outlet />
      </main>

      <footer className="border-t px-4 py-4 text-center text-xs text-muted-foreground">
        Tsunagu-Work
      </footer>
    </div>
  )
}
