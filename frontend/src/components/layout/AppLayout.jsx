import { useTranslation } from "react-i18next"
import { Link, Outlet } from "react-router"
import { useCurrentContext } from "@/features/organization/hooks/useCurrentContext"
import { AppHeader } from "./AppHeader"
import { AppSidebar } from "./AppSidebar"
import { BrandLogo } from "./BrandLogo"
import { filterNavigation } from "./navigationAccess"

export function AppLayout({ navigation: allNavigation = [], homeTo }) {
  const { t } = useTranslation()
  const context = useCurrentContext()
  // Desktop と Mobile に同じ絞り込み結果を渡し、表示メニューを一致させる
  const navigation = filterNavigation(allNavigation, context)
  const logo = <BrandLogo className="max-sm:text-base" />
  const brand = homeTo ? (
    <Link to={homeTo} aria-label={t("layout.home")} className="inline-flex min-h-11 items-center rounded-lg">
      {logo}
    </Link>
  ) : logo

  return (
    <div className="flex min-h-svh bg-background">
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
      {navigation.length > 0 && <AppSidebar brand={brand} navigation={navigation} />}
      <div className="min-w-0 flex-1">
        <AppHeader brand={brand} navigation={navigation} context={context} />
        <main
          id="main-content"
          tabIndex={-1}
          className="min-w-0 p-4 wrap-anywhere focus-visible:-outline-offset-2 sm:p-6 lg:p-8"
        >
          <Outlet />
        </main>
      </div>
    </div>
  )
}
