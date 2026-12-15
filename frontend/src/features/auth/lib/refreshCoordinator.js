import { ApiError, normalizeApiError } from "../../../api/errors.js"
import * as authApi from "../api/authApi.js"
import * as store from "./accessToken.js"
import { createAuthSessionControl } from "./authSessionControl.js"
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

// Legacy same-tab mode. Do not mix this with the coordinated application owner.
export function createRefreshCoordinator(owner, api = authApi) {
  return createCoordinator(owner, api, store)
}

// One owner per tab. The canonical origin must come from trusted deployment configuration.
export function createCoordinatedAuth(owner, { origin, browser = globalThis, tokens = store }) {
  return createCoordinator(owner, authApi, tokens, { origin, browser })
}

function createCoordinator({ getUser, onChange, sendMutation }, api, tokens, options) {
  let generation = 0
  let blocked = false
  let active = null
  let control
  let csrf = null
  let disposed = false

  function check(expected) {
    if (disposed || expected !== generation) throw new ApiError("cancelled")
  }

  function invalidate(expected) {
    check(expected)
    clearLocal()
  }

  function clearLocal() {
    generation++
    blocked = true
    tokens.clearAccessToken()
    const obsolete = active
    const pendingCsrf = csrf
    // In coordinated mode the signal cancels queuing and Me, never an in-flight POST.
    if (control || obsolete?.confirming) obsolete?.controller.abort()
    pendingCsrf?.controller.abort()
    onChange(null)
  }

  function commit(expected, candidate, user, newLogin) {
    check(expected)
    tokens.setAccessToken(candidate)
    if (newLogin) {
      generation++
      blocked = false
    }
    const session = Object.freeze({ user, expiresAt: candidate.expiresAt })
    const committed = generation
    try {
      onChange(session)
    } catch (error) {
      if (committed === generation) invalidate(committed)
      throw normalizeApiError(error)
    }
    return session
  }

  function commitVerifiedLogin(expected, candidate, user) {
    check(expected)
    if (control || (active && !active.confirming)) throw new ApiError("busy")
    const obsolete = active
    const session = commit(expected, candidate, profile(user), true)
    obsolete?.controller.abort()
    return session
  }

  async function verify(flight, transaction) {
    const { generation: expected, signal, credentials } = flight
    check(expected)
    flight.started = true
    const current = credentials ? null : getUser()
    const previous = current === null ? null : profile(current)
    if (!credentials && !previous && tokens.getAccessToken()) throw new ApiError("authentication")

    const { candidate, user } = credentials
      ? await api.login(credentials, undefined, transaction.beforePost)
      : await api.refresh(transaction ? undefined : signal, transaction?.beforePost)
    transaction?.received()
    check(expected)
    if (signal.aborted) throw new ApiError("cancelled")
    store.requireAccessToken(candidate)
    const refreshed = profile(user)
    flight.confirming = true
    let me
    try {
      me = profile(await api.getMe(candidate, signal))
    } catch (error) {
      const failure = normalizeApiError(error)
      if (!credentials || failure.kind === "cancelled") throw failure
      const { status, code, retryAfterSeconds } = failure
      throw new ApiError("confirmation", { status, code, retryAfterSeconds })
    }
    check(expected)
    if (!sameIdentity(refreshed, me) || (previous && !sameIdentity(previous, me)) ||
      (credentials && strip(me.email).toLowerCase() !== strip(credentials.email).toLowerCase())) {
      throw new ApiError("invalidResponse")
    }
    store.requireAccessToken(candidate)
    return () => {
      if (signal.aborted) throw new ApiError("cancelled")
      return commit(expected, candidate, me, Boolean(credentials))
    }
  }

  async function run(flight) {
    const expected = flight.generation
    try {
      check(expected)
      if (control) {
        return await control.run(flight.credentials ? "login" : "refresh", flight.signal,
          transaction => verify(flight, transaction),
          () => { if (expected === generation) invalidate(expected) })
      }
      const finish = await verify(flight)
      return finish()
    } catch (error) {
      if (!control) invalidate(expected)
      throw normalizeApiError(error)
    } finally {
      if (active === flight) active = null
    }
  }

  function start(expected, credentials, signal) {
    const controller = new AbortController()
    const flight = {
      generation: expected, credentials, controller, waiters: 0, started: false,
      signal: signal ? AbortSignal.any([signal, controller.signal]) : controller.signal,
    }
    active = flight
    flight.promise = Promise.resolve().then(() => run(flight))
    return flight
  }

  async function login({ email, password }, signal) {
    if (disposed || signal?.aborted) throw new ApiError("cancelled")
    if (active || csrf) throw new ApiError("busy")
    const expected = generation
    const session = await start(expected, { email, password }, signal).promise
    check(expected + 1)
    return session
  }

  async function request(signal, expected = generation) {
    if (signal?.aborted) throw new ApiError("cancelled")
    check(expected)
    if (blocked) throw new ApiError("authentication")
    if (csrf || active?.credentials) throw new ApiError("busy")
    const flight = active?.generation === expected ? active : start(expected)
    flight.waiters++

    // Keep observing the shared outcome even when the last waiter cancels.
    let cancel
    try {
      const waiting = signal ? new Promise((resolve, reject) => {
        flight.promise.then(resolve, reject)
        cancel = () => {
          if (control && !flight.started && --flight.waiters === 0) flight.controller.abort()
          reject(new ApiError("cancelled"))
        }
        signal.addEventListener("abort", cancel, { once: true })
      }) : flight.promise
      const result = await waiting
      check(expected)
      if (signal?.aborted) throw new ApiError("cancelled")
      return result
    } finally {
      if (cancel) signal.removeEventListener("abort", cancel)
    }
  }

  async function whenSettled() {
    const pending = active ?? csrf
    if (pending) await Promise.allSettled([pending.promise])
  }

  const coordinator = {
    request, invalidate, whenSettled, commitVerifiedLogin,
    get generation() { return generation },
    get blocked() { return blocked },
    get active() { return active !== null },
    get csrfActive() { return csrf !== null },
    get controlStatus() { return control?.status },
  }
  if (!options) return coordinator

  function invalidateLocal() {
    if (!disposed) invalidate(generation)
  }

  try {
    control = createAuthSessionControl(options, invalidateLocal)
    // A recreated owner has no proof of the old in-memory token's epoch.
    if (getUser() || tokens.getAccessToken()) invalidateLocal()
  } catch {
    control?.dispose()
    invalidateLocal()
    throw new ApiError("authentication")
  }

  async function withCsrf(signal, send) {
    if (disposed || signal?.aborted) throw new ApiError("cancelled")
    if (active || csrf) throw new ApiError("busy")
    const controller = new AbortController()
    const waiting = signal ? AbortSignal.any([signal, controller.signal]) : controller.signal
    csrf = { controller, promise: control.run("csrf", waiting, send, invalidateLocal) }
    try {
      return await csrf.promise
    } finally {
      csrf = null
    }
  }

  function dispose() {
    if (disposed) return
    disposed = true
    try {
      control.dispose()
    } finally {
      clearLocal()
    }
  }

  return Object.assign(coordinator, {
    login, dispose, reconcile: control.reconcile,
    mutate: operation => withCsrf(operation.signal, tx => sendMutation(operation, tx)),
    getCsrfToken: signal => withCsrf(signal, () => api.getCsrfToken()),
    signup: (data, signal) => withCsrf(signal, tx => api.signup(data, undefined, tx.beforePost)),
    verifyEmail: (data, signal) => withCsrf(signal, tx => api.verifyEmail(data, undefined, tx.beforePost)),
    resendVerificationCode: (data, signal) =>
      withCsrf(signal, tx => api.resendVerificationCode(data, undefined, tx.beforePost)),
  })
}
