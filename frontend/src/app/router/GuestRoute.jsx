import { Navigate, Outlet } from "react-router"
import { useAuth } from "@/features/auth/hooks/useAuth"

export function GuestRoute() {
  const { status } = useAuth()
  return status === "authenticated" ? <Navigate to="/app" replace /> : <Outlet />
}
