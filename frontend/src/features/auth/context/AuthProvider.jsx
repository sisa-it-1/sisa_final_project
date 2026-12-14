import { useCallback, useLayoutEffect, useRef, useState } from "react"
import { useQueryClient } from "@tanstack/react-query"
import { ApiError, normalizeApiError } from "@/api/errors"
import { getMe, login } from "../api/authApi"
import { clearAccessToken, getAccessToken, requireAccessToken, setAccessToken } from "../lib/accessToken"
import { strip } from "../lib/inputValidation"
import { AuthContext } from "./AuthContext"

const anonymous = { status: "anonymous", user: null, expired: false }

// There are no public queries to preserve yet. Remove synchronously so a
// delayed cancellation cannot clear data belonging to a later session.
function clearSessionCache(queryClient) {
  const pending = queryClient.cancelQueries()
  queryClient.clear()
  return pending
}

export function AuthProvider({ children }) {
  const queryClient = useQueryClient()
  const [auth, setAuth] = useState(anonymous)
  const active = useRef(null)

  useLayoutEffect(() => () => {
    const request = active.current
    active.current = null
    request?.abort()
    clearAccessToken()
    clearSessionCache(queryClient)
  }, [queryClient])

  const checkSession = useCallback(() => {
    if (auth.status !== "authenticated" || active.current || getAccessToken()) return
    setAuth({ ...anonymous, expired: true })
    clearSessionCache(queryClient)
  }, [auth.status, queryClient])

  useLayoutEffect(() => {
    if (auth.status !== "authenticated") return

    let timer
    let disposed = false
    function checkExpiry() {
      if (disposed) return
      clearTimeout(timer)
      const remaining = auth.expiresAt - Date.now()
      checkSession()
      if (remaining > 0) timer = setTimeout(checkExpiry, Math.min(remaining, 2147483647))
    }

    checkExpiry()
    window.addEventListener("focus", checkExpiry)
    window.addEventListener("pageshow", checkExpiry)
    document.addEventListener("visibilitychange", checkExpiry)
    return () => {
      disposed = true
      clearTimeout(timer)
      window.removeEventListener("focus", checkExpiry)
      window.removeEventListener("pageshow", checkExpiry)
      document.removeEventListener("visibilitychange", checkExpiry)
    }
  }, [auth, checkSession])

  async function signIn(credentials, signal) {
    if (signal.aborted) throw new ApiError("cancelled")
    if (active.current || getAccessToken()) throw new ApiError("busy")

    const request = new AbortController()
    active.current = request
    setAuth({ ...anonymous, status: "authenticating" })

    function cancel() {
      if (active.current !== request) return
      active.current = null
      request.abort()
      setAuth(anonymous)
    }

    function assertCurrent() {
      if (active.current !== request || request.signal.aborted) throw new ApiError("cancelled")
    }

    signal.addEventListener("abort", cancel, { once: true })
    let confirming = false
    try {
      const { candidate, user } = await login(credentials, request.signal)
      assertCurrent()
      confirming = true
      const me = await getMe(candidate, request.signal)
      assertCurrent()
      requireAccessToken(candidate)
      // Both response schemas require ACTIVE. Use the latest display name.
      if (
        me.userId !== user.userId ||
        strip(me.email).toLowerCase() !== credentials.email ||
        strip(user.email).toLowerCase() !== credentials.email
      ) {
        throw new ApiError("invalidResponse")
      }

      await clearSessionCache(queryClient)
      assertCurrent()
      // setAccessToken checks expiry again immediately before committing.
      setAccessToken(candidate)
      setAuth({ status: "authenticated", user: me, expiresAt: candidate.expiresAt, expired: false })
    } catch (error) {
      assertCurrent()
      setAuth(anonymous)
      const failure = normalizeApiError(error)
      if (confirming && failure.kind !== "cancelled") {
        throw new ApiError("confirmation", { status: failure.status, code: failure.code })
      }
      throw failure
    } finally {
      signal.removeEventListener("abort", cancel)
      if (active.current === request) active.current = null
    }
  }

  return (
    <AuthContext.Provider value={{ ...auth, signIn, checkSession }}>
      {children}
    </AuthContext.Provider>
  )
}
