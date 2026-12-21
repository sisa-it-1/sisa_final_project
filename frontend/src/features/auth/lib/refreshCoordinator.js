import { ApiError, normalizeApiError } from "../../../api/errors.js"
import * as authApi from "../api/authApi.js"
import * as store from "./accessToken.js"
import { createAuthSessionControl } from "./authSessionControl.js"
import { createGoogleAuthLifecycle } from "./googleAuthLifecycle.js"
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
export function createCoordinatedAuth(owner, { origin, browser = globalThis, tokens = store, env }) {
  return createCoordinator(owner, authApi, tokens, { origin, browser, env })
}

function createCoordinator(owner, api, tokens, options) {
  const { getUser, onChange, sendMutation } = owner
  let google
  let generation = 0
  let blocked = false
  let active = null
  let control
  let sessionTarget = null
  let activeContext = null
  let csrf = null
  let ending = null
  let logoutAttempt = null
  let recoveredOperation = null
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
    sessionTarget = null
    activeContext = null
    tokens.clearAccessToken()
    const obsolete = active
    const pendingCsrf = csrf
    // In coordinated mode the signal cancels queuing and Me, never an in-flight POST.
    if (control || obsolete?.confirming) obsolete?.controller.abort()
    pendingCsrf?.controller.abort()
    google?.invalidate()
    onChange(null)
  }

  function commit(expected, candidate, user, replacesContext, context) {
    check(expected)
    tokens.setAccessToken(candidate)
    const contextChanged = activeContext &&
      (activeContext.scope !== context.scope || activeContext.tenantId !== context.tenantId)
    if (replacesContext || contextChanged) {
      generation++
      blocked = false
      // Publication can synchronously unmount the guest route.
      active?.login?.google?.committed()
    }
    activeContext = context
    const session = Object.freeze({ user, expiresAt: candidate.expiresAt, ...context })
    if (control) sessionTarget = control.capture()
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
    const session = commit(expected, candidate, profile(user), true, { scope: "ACCOUNT", tenantId: null })
    obsolete?.controller.abort()
    return session
  }

  function dispatchLogin({ method, input }, transaction) {
    if (method === "local") return api.login(input, undefined, transaction.beforePost)
    if (method === "google") return api.googleLogin(input, transaction.beforePost)
    throw new ApiError("validation")
  }

  async function verify(flight, transaction) {
    const { generation: expected, signal, login, tenant } = flight
    check(expected)
    flight.started = true
    if (login) flight.target = control.capture()
    const current = login ? null : getUser()
    const previous = current === null ? null : profile(current)
    if (!login && !previous && tokens.getAccessToken()) throw new ApiError("authentication")

    const { candidate, user, context } = tenant
      ? await api.selectTenant(tenant.id, tenant.token, transaction.beforePost)
      : login
        ? await dispatchLogin(login, transaction)
        : await api.refresh(transaction ? undefined : signal, transaction?.beforePost)
    // An acknowledged login can authorize a logout targeting this operation.
    let googleUser
    if (login?.method === "google") {
      if (context?.scope !== "ACCOUNT" || context.tenantId !== null) throw new ApiError("invalidResponse")
      googleUser = profile(user)
    }
    transaction?.received()
    if (login) flight.accepted = true
    check(expected)
    if (signal.aborted) throw new ApiError("cancelled")
    if (tenant && (context.scope !== "TENANT" || context.tenantId !== tenant.id)) {
      throw new ApiError("invalidResponse")
    }
    store.requireAccessToken(candidate)
    const refreshed = googleUser ?? profile(user)
    flight.confirming = true
    let me
    try {
      me = profile(await api.getMe(candidate, signal))
    } catch (error) {
      const failure = normalizeApiError(error)
      if (!login || failure.kind === "cancelled") throw failure
      const { status, code, retryAfterSeconds } = failure
      throw new ApiError("confirmation", { status, code, retryAfterSeconds })
    }
    check(expected)
    if (!sameIdentity(refreshed, me) || (previous && !sameIdentity(previous, me)) ||
      (login?.method === "local" && strip(me.email).toLowerCase() !== strip(login.input.email).toLowerCase())) {
      throw new ApiError("invalidResponse")
    }
    store.requireAccessToken(candidate)
    return () => {
      if (signal.aborted) throw new ApiError("cancelled")
      return commit(expected, candidate, me, Boolean(login || tenant), context)
    }
  }

  async function run(flight) {
    const expected = flight.generation
    try {
      check(expected)
      if (control) {
        const kind = flight.tenant ? "tenant-context" : flight.login ? "login" : "refresh"
        return await control.run(kind, flight.signal,
          transaction => verify(flight, transaction),
          () => { if (expected === generation) invalidate(expected) },
          flight.target, flight.login && { method: flight.login.method, google: flight.login.google })
      }
      const finish = await verify(flight)
      return finish()
    } catch (error) {
      if (!control) invalidate(expected)
      throw normalizeApiError(error)
    } finally {
      flight.login = null
      if (active === flight) active = null
    }
  }

  function start(expected, { login, signal, tenant } = {}) {
    const controller = new AbortController()
    const flight = {
      generation: expected, login, tenant, controller, waiters: 0, started: false,
      target: control?.capture(),
      signal: signal ? AbortSignal.any([signal, controller.signal]) : controller.signal,
    }
    active = flight
    flight.promise = Promise.resolve().then(() => run(flight))
    return flight
  }

  async function login(credentials, signal, attempt) {
    const method = attempt ? "google" : "local"
    const input = method === "local"
      ? { email: credentials?.email, password: credentials?.password }
      : credentials
    if (disposed || signal?.aborted) throw new ApiError("cancelled")
    if (ending || active || csrf) throw new ApiError("busy")
    attempt?.check()
    const expected = generation
    const flight = start(expected, { login: { method, input, google: attempt }, signal })
    if (!attempt) google.actions.cancel()
    const session = await flight.promise
    check(expected + 1)
    return session
  }

  async function selectTenant(id, token) {
    api.validateTenantSelection(id)
    if (disposed) throw new ApiError("cancelled")
    if (ending || active || csrf) throw new ApiError("busy")
    if (!getUser() || !sessionTarget) throw new ApiError("authentication")
    const expected = generation
    await start(expected, { tenant: { id, token } }).promise
    check(expected + 1)
  }

  async function request(signal, expected = generation) {
    if (signal?.aborted) throw new ApiError("cancelled")
    check(expected)
    if (blocked) throw new ApiError("authentication")
    if (csrf || active?.login || active?.tenant) throw new ApiError("busy")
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
    if (ending) await Promise.allSettled([ending])
    await control?.whenInspected()
    await google?.whenSettled()
  }

  const coordinator = {
    request, invalidate, whenSettled, commitVerifiedLogin,
    get generation() { return generation },
    get blocked() { return blocked },
    get active() { return active !== null || ending !== null },
    get csrfActive() { return csrf !== null },
    get contextActive() { return Boolean(active?.tenant) },
    get controlStatus() { return control?.status },
    get recoverable() { return Boolean(control?.recoverable) && !ending && !active && !csrf },
    // Only the initiating tab can distinguish a rejection from a pre-dispatch failure.
    get logoutPhase() {
      const record = control?.capture()
      if (record?.kind !== "logout" || record.operation === logoutAttempt?.targetOperation ||
        record.operation === recoveredOperation) return null
      return record.operation === logoutAttempt?.operation ? logoutAttempt.phase : "remote"
    },
    get logoutReplaced() {
      const record = control?.capture()
      return Boolean(logoutAttempt && record && record.epoch !== logoutAttempt.epoch)
    },
  }
  if (!options) return coordinator

  function invalidateLocal() {
    if (!disposed && !ending) invalidate(generation)
  }

  try {
    control = createAuthSessionControl(options, invalidateLocal, () => google?.check())
    // A recreated owner has no proof of the old in-memory token's epoch.
    if (getUser() || tokens.getAccessToken()) invalidateLocal()
  } catch {
    control?.dispose()
    invalidateLocal()
    throw new ApiError("authentication")
  }

  async function withCsrf(signal, send) {
    if (disposed || signal?.aborted) throw new ApiError("cancelled")
    if (ending || active || csrf) throw new ApiError("busy")
    const controller = new AbortController()
    const waiting = signal ? AbortSignal.any([signal, controller.signal]) : controller.signal
    csrf = { controller, promise: Promise.resolve().then(() => control.run("csrf", waiting, send, invalidateLocal)) }
    try {
      return await csrf.promise
    } finally {
      csrf = null
    }
  }

  function logout() {
    if (ending) return ending
    if (disposed) return Promise.reject(new ApiError("cancelled"))
    if (!sessionTarget && active?.generation !== generation) {
      return Promise.reject(new ApiError("authentication"))
    }

    // Pin the target before abort listeners, cache removal or another tab can reenter.
    const prior = active ?? csrf
    const pendingLogin = !sessionTarget && active?.login ? active : null
    const target = sessionTarget ?? active.target
    // Pin the intent even if cancellation prevents creation of a logout record.
    logoutAttempt = { epoch: target?.epoch, targetOperation: target?.operation }
    const controller = new AbortController()
    let localFailure
    function checkOwner() {
      if (disposed) throw new ApiError("cancelled")
    }

    // Share one promise even with synchronous callers inside clearLocal. Wait only
    // for the predecessor, outside the lock, never for our own settlement.
    ending = Promise.resolve().then(async () => {
      if (prior) await Promise.allSettled([prior.promise])
      // An unaccepted login cannot authorize deletion of an earlier cookie.
      if (pendingLogin && !pendingLogin.accepted) throw new ApiError("cancelled")
      if (!target || (!pendingLogin && target.kind === "login" && target.state === "pending")) {
        throw new ApiError("authentication")
      }
      await control.run("logout", controller.signal, async transaction => {
        const pending = control.capture()
        logoutAttempt.epoch = pending.epoch
        logoutAttempt.operation = pending.operation
        logoutAttempt.phase = "preparing"
        checkOwner()
        await api.logout(undefined, () => {
          checkOwner()
          transaction.beforePost()
          logoutAttempt.phase = "dispatched"
        })
        transaction.received()
        logoutAttempt.phase = "received"
      }, invalidateLocal, target)
      if (localFailure) throw localFailure
    }).finally(() => {
      ending = null
      if (disposed) control.dispose()
    })
    // A failing subscriber must not orphan the transport or leave waiters pending.
    try {
      clearLocal()
    } catch (error) {
      localFailure = normalizeApiError(error)
    }
    return ending
  }

  // Explicit recovery from a recoverable uncertainty. It shares the logout barrier
  // with every other mutation and retires all local state before the lock is held.
  function recover() {
    if (ending) return Promise.reject(new ApiError("busy"))
    if (disposed) return Promise.reject(new ApiError("cancelled"))
    if (active || csrf) return Promise.reject(new ApiError("busy"))
    control.reconcile()
    if (!control.recoverable) return Promise.reject(new ApiError("authentication"))
    const expected = control.capture()
    const controller = new AbortController()
    logoutAttempt = null
    ending = Promise.resolve().then(() => control.recover(controller.signal, expected, async transaction => {
      await api.logout(undefined, () => {
        if (disposed) throw new ApiError("cancelled")
        transaction.beforePost()
        recoveredOperation = control.capture().operation
      })
      transaction.received()
    }, invalidateLocal)).then(() => {}).finally(() => {
      ending = null
      if (disposed) control.dispose()
    })
    // No session can exist here, but never let a prior generation outlive the intent.
    clearLocal()
    return ending
  }

  function dispose() {
    if (disposed) return
    disposed = true
    google.dispose()
    try {
      // Let a queued logout persist its barrier, but never start a POST after disposal.
      if (ending) control.cancelInspections()
      else control.dispose()
    } finally {
      clearLocal()
    }
  }

  // Only the lifecycle closure can start the Google branch of the shared flight.
  google = createGoogleAuthLifecycle(options, {
    control,
    generation: () => generation,
    requireGuest(signal) {
      check(generation)
      owner.requireGuest?.(signal)
      if (getUser() || active || ending || csrf) throw new ApiError("busy")
    },
    challenge(signal, prepare) {
      return withCsrf(signal, transaction =>
        api.googleChallenge(prepare(control.capture(), transaction.beforePost)))
    },
    submit(ticket, signal, attempt) {
      const begin = waiting => login(ticket, waiting, attempt)
      return owner.executeLogin ? owner.executeLogin(begin, signal) : begin(signal)
    },
  })

  return Object.assign(coordinator, {
    google, logout, recover, selectTenant, dispose, reconcile: control.reconcile,
    async login(credentials, signal, method = "local") {
      if (method !== "local") throw new ApiError("validation")
      return login(credentials, signal)
    },
    mutate: operation => withCsrf(operation.signal, tx => sendMutation(operation, tx)),
    getCsrfToken: signal => withCsrf(signal, () => api.getCsrfToken()),
    signup: (data, signal) => withCsrf(signal, tx => api.signup(data, undefined, tx.beforePost)),
    verifyEmail: (data, signal) => withCsrf(signal, tx => api.verifyEmail(data, undefined, tx.beforePost)),
    resendVerificationCode: (data, signal) =>
      withCsrf(signal, tx => api.resendVerificationCode(data, undefined, tx.beforePost)),
  })
}
