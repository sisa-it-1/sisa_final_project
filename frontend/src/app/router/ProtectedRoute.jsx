import { useTranslation } from "react-i18next"
import { Navigate, Outlet } from "react-router"
import { LoadingState } from "@/components/common/LoadingState"
import { useAuth } from "@/features/auth/hooks/useAuth"

export function ProtectedRoute() {
  const { t } = useTranslation()
  const { status, user } = useAuth()

  if (["initializing", "authenticating", "loggingOut"].includes(status) || (status === "refreshing" && !user)) {
    const message = t(status === "refreshing" ? "auth.renewing" :
      status === "initializing" ? "auth.restoring" : "auth.checking")
    return (
      <main className="grid min-h-svh place-items-center">
        <h1 className="sr-only">{message}</h1>
        <LoadingState message={message} />
      </main>
    )
  }
  if (!user || (status !== "authenticated" && status !== "refreshing")) {
    return <Navigate to="/login" replace state={{ loginRequired: true }} />
  }
  return <Outlet />
}
