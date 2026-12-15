import { ApiError, normalizeApiError } from "../../../api/errors.js"
import * as authApi from "../api/authApi.js"
import { clearAccessToken, getAccessToken, requireAccessToken, setAccessToken } from "./accessToken.js"
import { isEmail, strip } from "./inputValidation.js"

function profile(value) {
  const { userId, email, displayName, status } = value ?? {}
  if (
    status !== "ACTIVE" || !Number.isSafeInteger(userId) || userId <= 0 ||
    typeof email !== "string" || !isEmail(strip(email).toLowerCase()) ||
    typeof displayName !== "string" || !displayName
  ) throw new ApiError("invalidResponse")
  return Object.freeze({ userId, email, displayName, status })
}

function sameIdentity(a, b) {
  return a.userId === b.userId && strip(a.email).toLowerCase() === strip(b.email).toLowerCase()
}

// Create once per application. The session owner supplies synchronous getUser
// and onChange callbacks. Only the owner may invalidate or confirm a new login.
export function createRefreshCoordinator({ getUser, onChange }, api = authApi) {
  let generation = 0
  let blocked = false
  let active = null

  function check(expected) {
    if (expected !== generation) throw new ApiError("cancelled")
  }

  function invalidate(expected) {
    check(expected)
    generation++
    blocked = true
    clearAccessToken()
    const obsolete = active
    onChange(null)
    // Do not abandon a cookie-changing request. Confirmation is read-only.
    if (obsolete?.confirming) obsolete.controller.abort()
  }

  function commit(expected, candidate, user, newLogin) {
    check(expected)
    setAccessToken(candidate)
    if (newLogin) {
      generation++
      blocked = false
    }
    const session = Object.freeze({ user, expiresAt: candidate.expiresAt })
    onChange(session)
    return session
  }

  // The owner must have independently confirmed this explicit login with Me.
  function commitVerifiedLogin(expected, candidate, user) {
    check(expected)
    if (active && !active.confirming) throw new ApiError("busy")
    const obsolete = active
    const session = commit(expected, candidate, profile(user), true)
    obsolete?.controller.abort()
    return session
  }

  async function run(flight) {
    const expected = flight.generation
    const { signal } = flight.controller
    try {
      check(expected)
      const current = getUser()
      const previous = current === null ? null : profile(current)
      if (!previous && getAccessToken()) throw new ApiError("authentication")

      const { candidate, user } = await api.refresh(signal)
      check(expected)
      requireAccessToken(candidate)
      const refreshed = profile(user)
      flight.confirming = true
      const me = profile(await api.getMe(candidate, signal))
      check(expected)
      if (!sameIdentity(refreshed, me) || (previous && !sameIdentity(previous, me))) {
        throw new ApiError("invalidResponse")
      }
      // setAccessToken rechecks expiry synchronously at the point of commitment.
      return commit(expected, candidate, me, false)
    } catch (error) {
      // Even a transport error may follow a completed rotation.
      invalidate(expected)
      throw normalizeApiError(error)
    } finally {
      if (active === flight) active = null
    }
  }

  async function request(signal, expected = generation) {
    if (signal?.aborted) throw new ApiError("cancelled")
    check(expected)
    if (blocked) throw new ApiError("authentication")

    if (!active || active.generation !== expected) {
      const flight = { generation: expected, controller: new AbortController(), confirming: false }
      flight.promise = Promise.resolve().then(() => run(flight))
      active = flight
    }

    // Keep observing the shared outcome even when the last waiter cancels.
    const shared = active.promise
    let cancel
    try {
      const waiting = signal ? new Promise((resolve, reject) => {
        shared.then(resolve, reject)
        cancel = () => reject(new ApiError("cancelled"))
        signal.addEventListener("abort", cancel, { once: true })
      }) : shared
      const result = await waiting
      check(expected)
      if (signal?.aborted) throw new ApiError("cancelled")
      return result
    } finally {
      if (cancel) signal.removeEventListener("abort", cancel)
    }
  }

  // After invalidation, wait for the old transport before starting login/logout.
  async function whenSettled() {
    if (active) await Promise.allSettled([active.promise])
  }

  return {
    request, invalidate, whenSettled, commitVerifiedLogin,
    get generation() { return generation },
    get blocked() { return blocked },
    get active() { return active !== null },
  }
}
