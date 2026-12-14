import { useTranslation } from "react-i18next"
import { Navigate, Outlet } from "react-router"
import { LoadingState } from "@/components/common/LoadingState"
import { useAuth } from "@/features/auth/hooks/useAuth"

export function ProtectedRoute() {
  const { t } = useTranslation()
  const { status } = useAuth()

  if (status === "authenticating") {
    return (
      <main className="grid min-h-svh place-items-center">
        <h1 className="sr-only">{t("auth.checking")}</h1>
        <LoadingState message={t("auth.checking")} />
      </main>
    )
  }
  if (status !== "authenticated") {
    return <Navigate to="/login" replace state={{ loginRequired: true }} />
  }
  return <Outlet />
}
