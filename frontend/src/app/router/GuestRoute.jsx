import { useEffect } from "react"
import { useTranslation } from "react-i18next"
import { Navigate, Outlet } from "react-router"
import { LoadingState } from "@/components/common/LoadingState"
import { AuthBlockedState } from "@/features/auth/components/AuthBlockedState"
import { useAuth } from "@/features/auth/hooks/useAuth"

export function GuestRoute() {
  const { t } = useTranslation()
  const { status, logoutNotice, user } = useAuth()
  useEffect(() => {
    if (status === "unavailable" && logoutNotice) document.getElementById("main-content")?.focus()
  }, [status, logoutNotice])

  if (status === "unavailable") return <AuthBlockedState />

  if (status === "loggingOut") return <LoadingState message={t(logoutNotice ?? "auth.loggingOut")} />
  if (status === "initializing" || status === "refreshing") {
    return <LoadingState message={t(status === "refreshing" ? "auth.renewing" : "auth.restoring")} />
  }
  // Keep the submitting form mounted until the coordinated login settles.
  return status === "authenticated" && user ? <Navigate to="/app" replace /> : <Outlet />
}
