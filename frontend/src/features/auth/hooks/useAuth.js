import { useContext, useLayoutEffect } from "react"
import { AuthContext } from "../context/AuthContext"
import { hasAccessToken } from "../lib/accessToken"

export function useAuth() {
  const auth = useContext(AuthContext)
  // A suspended tab can render before its expiry timer runs.
  const invalid = auth?.status === "authenticated" &&
    (auth.user?.status !== "ACTIVE" || !hasAccessToken(auth.expiresAt))

  useLayoutEffect(() => {
    if (invalid) auth.checkSession()
  }, [auth, invalid])

  if (!auth) throw new Error("useAuth must be used inside AuthProvider")
  if (invalid) return { status: "anonymous", user: null, expired: true, signIn: auth.signIn }
  const { status, user, expired, signIn } = auth
  return { status, user, expired, signIn }
}
