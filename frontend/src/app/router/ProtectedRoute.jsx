import { useTranslation } from "react-i18next"
import { Navigate, Outlet } from "react-router"
import { LoadingState } from "@/components/common/LoadingState"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { loginRedirectState } from "@/features/auth/lib/logoutPresentation"

export function ProtectedRoute() {
  const { t } = useTranslation()
  const auth = useAuth()
  const { status, user, logoutNotice } = auth

  if (["initializing", "authenticating", "loggingOut"].includes(status) || (status === "refreshing" && !user)) {
    const message = t(status === "loggingOut" ? logoutNotice ?? "auth.loggingOut" :
      status === "refreshing" ? "auth.renewing" :
      status === "initializing" ? "auth.restoring" : "auth.checking")
    return (
      <main className="grid min-h-svh place-items-center">
        <h1 className="sr-only">{message}</h1>
        <LoadingState message={message} />
      </main>
    )
  }
  if (!user || (status !== "authenticated" && status !== "refreshing")) {
    return <Navigate to="/login" replace state={loginRedirectState(auth)} />
  }
  return <Outlet />
}
