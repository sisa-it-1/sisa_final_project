
import { ApiError, normalizeApiError } from "../../../api/errors.js"
import * as authApi from "../api/authApi.js"
import * as store from "./accessToken.js"
import { createAuthSessionControl } from "./authSessionControl.js"
import { isEmail, strip } from "./inputValidation.js"

function profile(value) {
  const { userId, email, displayName, status } = value ?? {}

  if (
    status !== "ACTIVE" ||
    !Number.isSafeInteger(userId) ||
    userId <= 0 ||
    typeof email !== "string" ||
    !isEmail(strip(email).toLowerCase()) ||
    typeof displayName !== "string" ||
    !displayName
  ) {
    throw new ApiError("invalidResponse")
  }

  return Object.freeze({ userId, email, displayName, status })
}

function sameIdentity(a, b) {
  return (
    a.userId === b.userId &&
    strip(a.email).toLowerCase() === strip(b.email).toLowerCase()
  )
}

function sessionContext(scope, tenantId) {
  if (
    scope !== "ACCOUNT" &&
    scope !== "TENANT"
  ) {
    throw new ApiError("invalidResponse")
  }

  if (
    scope === "ACCOUNT" &&
    tenantId !== null
  ) {
    throw new ApiError("invalidResponse")
  }

  if (
    scope === "TENANT" &&
    (
      typeof tenantId !== "string" ||
      !/^[1-9]\d{0,18}$/.test(tenantId)
    )
  ) {
    throw new ApiError("invalidResponse")
  }

  return Object.freeze({ scope, tenantId })
}

function sameContext(a, b) {
  return (
    a.scope === b.scope &&
    a.tenantId === b.tenantId
  )
}

// Legacy same-tab mode.
export function createRefreshCoordinator(owner, api = authApi) {
  return createCoordinator(owner, api, store)
}

// Coordinated application mode.
export function createCoordinatedAuth(
  owner,
  { origin, browser = globalThis, tokens = store }
) {
  return createCoordinator(owner, authApi, tokens, {
    origin,
    browser,
  })
}

function createCoordinator(
  { getUser, onChange, sendMutation },
  api,
  tokens,
  options
) {
  let generation = 0
  let blocked = false
  let active = null
  let control
  let sessionTarget = null
  let csrf = null
  let ending = null
  let logoutAttempt = null
  let disposed = false

  let currentContext = sessionContext("ACCOUNT", null)

  function check(expected) {
    if (disposed || expected !== generation) {
      throw new ApiError("cancelled")
    }
  }

  function invalidate(expected) {
    check(expected)
    clearLocal()
  }

  function clearLocal() {
    generation++
    blocked = true
    sessionTarget = null
    currentContext = sessionContext("ACCOUNT", null)

    tokens.clearAccessToken()

    const obsolete = active
    const pendingCsrf = csrf

    // Never abort an already dispatched coordinated POST.
    if (control || obsolete?.confirming) {
      obsolete?.controller.abort()
    }

    pendingCsrf?.controller.abort()

    onChange(null)
  }

  function commit(
    expected,
    candidate,
    user,
    newLogin,
    context = currentContext,
    contextChange = false
  ) {
    check(expected)

    tokens.setAccessToken(candidate)

    if (newLogin || contextChange) {
      generation++
      blocked = false
    }

    currentContext = sessionContext(
      context.scope,
      context.tenantId
    )

    const session = Object.freeze({
      user,
      expiresAt: candidate.expiresAt,
      scope: currentContext.scope,
      tenantId: currentContext.tenantId,
    })

    if (control) {
      sessionTarget = control.capture()
    }

    const committed = generation

    try {
      onChange(session)
    } catch (error) {
      if (committed === generation) {
        invalidate(committed)
      }

      throw normalizeApiError(error)
    }

    return session
  }

  function commitVerifiedLogin(expected, candidate, user) {
    check(expected)

    if (control || (active && !active.confirming)) {
      throw new ApiError("busy")
    }

    const obsolete = active

    const session = commit(
      expected,
      candidate,
      profile(user),
      true,
      sessionContext("ACCOUNT", null)
    )

    obsolete?.controller.abort()

    return session
  }

  async function verify(flight, transaction) {
    const {
      generation: expected,
      signal,
      credentials,
    } = flight

    check(expected)

    flight.started = true

    if (credentials) {
      flight.target = control.capture()
    }

    const current = credentials ? null : getUser()
    const previous = current === null ? null : profile(current)

    if (
      !credentials &&
      !previous &&
      tokens.getAccessToken()
    ) {
      throw new ApiError("authentication")
    }

    const result = credentials
      ? await api.login(
          credentials,
          undefined,
          transaction?.beforePost
        )
      : await api.refresh(
          transaction ? undefined : signal,
          transaction?.beforePost
        )

    transaction?.received()

    if (credentials) {
      flight.accepted = true
    }

    check(expected)

    if (signal.aborted) {
      throw new ApiError("cancelled")
    }

    const { candidate, user } = result

    store.requireAccessToken(candidate)

    const refreshed = profile(user)

    const context = sessionContext(
      result.scope ?? "ACCOUNT",
      result.tenantId ?? null
    )

    if (
      !credentials &&
      !sameContext(context, currentContext)
    ) {
      throw new ApiError("invalidResponse")
    }

    flight.confirming = true

    let me

    try {
      me = profile(
        await api.getMe(candidate, signal)
      )
    } catch (error) {
      const failure = normalizeApiError(error)

      if (
        !credentials ||
        failure.kind === "cancelled"
      ) {
        throw failure
      }

      const {
        status,
        code,
        retryAfterSeconds,
      } = failure

      throw new ApiError("confirmation", {
        status,
        code,
        retryAfterSeconds,
      })
    }

    check(expected)

    if (
      !sameIdentity(refreshed, me) ||
      (previous && !sameIdentity(previous, me)) ||
      (
        credentials &&
        strip(me.email).toLowerCase() !==
          strip(credentials.email).toLowerCase()
      )
    ) {
      throw new ApiError("invalidResponse")
    }

    store.requireAccessToken(candidate)

    return () => {
      if (signal.aborted) {
        throw new ApiError("cancelled")
      }

      return commit(
        expected,
        candidate,
        me,
        Boolean(credentials),
        context
      )
    }
  }

  async function run(flight) {
    const expected = flight.generation

    try {
      check(expected)

      if (control) {
        return await control.run(
          flight.credentials ? "login" : "refresh",
          flight.signal,
          transaction => verify(flight, transaction),
          () => {
            if (expected === generation) {
              invalidate(expected)
            }
          }
        )
      }

      const finish = await verify(flight)
      return finish()
    } catch (error) {
      if (!control) {
        invalidate(expected)
      }

      throw normalizeApiError(error)
    } finally {
      if (active === flight) {
        active = null
      }
    }
  }

  function start(expected, credentials, signal) {
    const controller = new AbortController()

    const flight = {
      generation: expected,
      credentials,
      controller,
      waiters: 0,
      started: false,
      target: control?.capture(),
      signal: signal
        ? AbortSignal.any([signal, controller.signal])
        : controller.signal,
    }

    active = flight

    flight.promise = Promise.resolve().then(
      () => run(flight)
    )

    return flight
  }

  async function login({ email, password }, signal) {
    if (disposed || signal?.aborted) {
      throw new ApiError("cancelled")
    }

    if (ending || active || csrf) {
      throw new ApiError("busy")
    }

    const expected = generation

    const session = await start(
      expected,
      { email, password },
      signal
    ).promise

    check(expected + 1)

    return session
  }

  async function request(signal, expected = generation) {
    if (signal?.aborted) {
      throw new ApiError("cancelled")
    }

    check(expected)

    if (blocked) {
      throw new ApiError("authentication")
    }

    if (csrf || active?.credentials) {
      throw new ApiError("busy")
    }

    const flight =
      active?.generation === expected
        ? active
        : start(expected)

    flight.waiters++

    let cancel

    try {
      const waiting = signal
        ? new Promise((resolve, reject) => {
            flight.promise.then(resolve, reject)

            cancel = () => {
              if (
                control &&
                !flight.started &&
                --flight.waiters === 0
              ) {
                flight.controller.abort()
              }

              reject(new ApiError("cancelled"))
            }

            signal.addEventListener(
              "abort",
              cancel,
              { once: true }
            )
          })
        : flight.promise

      const result = await waiting

      check(expected)

      if (signal?.aborted) {
        throw new ApiError("cancelled")
      }

      return result
    } finally {
      if (cancel) {
        signal.removeEventListener("abort", cancel)
      }
    }
  }

  async function whenSettled() {
    const pending = active ?? csrf

    if (pending) {
      await Promise.allSettled([pending.promise])
    }

    if (ending) {
      await Promise.allSettled([ending])
    }

    await control?.whenInspected()
  }

  const coordinator = {
    request,
    invalidate,
    whenSettled,
    commitVerifiedLogin,

    get generation() {
      return generation
    },

    get blocked() {
      return blocked
    },

    get active() {
      return active !== null || ending !== null
    },

    get csrfActive() {
      return csrf !== null
    },

    get controlStatus() {
      return control?.status
    },

    get scope() {
      return currentContext.scope
    },

    get tenantId() {
      return currentContext.tenantId
    },

    get logoutPhase() {
      const record = control?.capture()

      if (
        record?.kind !== "logout" ||
        record.operation === logoutAttempt?.targetOperation
      ) {
        return null
      }

      return record.operation === logoutAttempt?.operation
        ? logoutAttempt.phase
        : "remote"
    },

    get logoutReplaced() {
      const record = control?.capture()

      return Boolean(
        logoutAttempt &&
        record &&
        record.epoch !== logoutAttempt.epoch
      )
    },
  }

  if (!options) {
    return coordinator
  }

  function invalidateLocal() {
    if (!disposed && !ending) {
      invalidate(generation)
    }
  }

  try {
    control = createAuthSessionControl(
      options,
      invalidateLocal
    )

    // A recreated owner cannot prove the previous token epoch.
    if (getUser() || tokens.getAccessToken()) {
      invalidateLocal()
    }
  } catch {
    control?.dispose()
    invalidateLocal()

    throw new ApiError("authentication")
  }

  async function withCsrf(signal, send) {
    if (disposed || signal?.aborted) {
      throw new ApiError("cancelled")
    }

    if (ending || active || csrf) {
      throw new ApiError("busy")
    }

    const controller = new AbortController()

    const waiting = signal
      ? AbortSignal.any([signal, controller.signal])
      : controller.signal

    csrf = {
      controller,
      promise: Promise.resolve().then(
        () => control.run(
          "csrf",
          waiting,
          send,
          invalidateLocal
        )
      ),
    }

    try {
      return await csrf.promise
    } finally {
      csrf = null
    }
  }

  async function changeTenantContext(
    tenantId,
    signal,
    clear = false
  ) {
    if (disposed || signal?.aborted) {
      throw new ApiError("cancelled")
    }

    if (!control) {
      throw new ApiError("authentication")
    }

    if (ending || active || csrf) {
      throw new ApiError("busy")
    }

    if (
      !clear &&
      (
        typeof tenantId !== "string" ||
        !/^[1-9]\d{0,18}$/.test(tenantId)
      )
    ) {
      throw new ApiError("validation")
    }

    if (blocked || !sessionTarget) {
      throw new ApiError("authentication")
    }

    const expected = generation
    const target = sessionTarget
    const previous = profile(getUser())

    if (!previous) {
      throw new ApiError("authentication")
    }

    const controller = new AbortController()

    const waiting = signal
      ? AbortSignal.any([signal, controller.signal])
      : controller.signal

    const operation = {
      controller,
      promise: null,
    }

    active = operation

    operation.promise = Promise.resolve().then(
      () => control.run(
        "context",
        waiting,
        async transaction => {
          check(expected)

          const result = clear
            ? await api.clearTenantContext(
                undefined,
                transaction.beforePost
              )
            : await api.switchTenant(
                tenantId,
                undefined,
                transaction.beforePost
              )

          transaction.received()

          check(expected)

          if (waiting.aborted) {
            throw new ApiError("cancelled")
          }

          const candidate = result.candidate
          const returnedUser = profile(result.user)

          const context = sessionContext(
            result.scope,
            result.tenantId
          )

          if (
            !sameIdentity(previous, returnedUser) ||
            (
              clear
                ? context.scope !== "ACCOUNT" ||
                  context.tenantId !== null
                : context.scope !== "TENANT" ||
                  context.tenantId !== tenantId
            )
          ) {
            throw new ApiError("invalidResponse")
          }

          store.requireAccessToken(candidate)

          const me = profile(
            await api.getMe(candidate, waiting)
          )

          check(expected)

          if (
            !sameIdentity(previous, me) ||
            !sameIdentity(returnedUser, me)
          ) {
            throw new ApiError("invalidResponse")
          }

          store.requireAccessToken(candidate)

          return () => {
            check(expected)

            if (waiting.aborted) {
              throw new ApiError("cancelled")
            }

            return commit(
              expected,
              candidate,
              me,
              false,
              context,
              true
            )
          }
        },
        () => {
          if (expected === generation) {
            invalidate(expected)
          }
        },
        target
      )
    ).finally(() => {
      if (active === operation) {
        active = null
      }
    })

    return operation.promise
  }

  function switchTenant(tenantId, signal) {
    return changeTenantContext(
      tenantId,
      signal,
      false
    )
  }

  function clearTenantContext(signal) {
    return changeTenantContext(
      null,
      signal,
      true
    )
  }

  function logout() {
    if (ending) {
      return ending
    }

    if (disposed) {
      return Promise.reject(new ApiError("cancelled"))
    }

    if (
      !sessionTarget &&
      active?.generation !== generation
    ) {
      return Promise.reject(new ApiError("authentication"))
    }

    const prior = active ?? csrf
    const pendingLogin =
      !sessionTarget && active?.credentials
        ? active
        : null

    const target = sessionTarget ?? active.target

    logoutAttempt = {
      epoch: target?.epoch,
      targetOperation: target?.operation,
    }

    const controller = new AbortController()

    let localFailure

    function checkOwner() {
      if (disposed) {
        throw new ApiError("cancelled")
      }
    }

    ending = Promise.resolve().then(async () => {
      if (prior) {
        await Promise.allSettled([prior.promise])
      }

      if (pendingLogin && !pendingLogin.accepted) {
        throw new ApiError("cancelled")
      }

      if (
        !target ||
        (
          !pendingLogin &&
          target.kind === "login" &&
          target.state === "pending"
        )
      ) {
        throw new ApiError("authentication")
      }

      await control.run(
        "logout",
        controller.signal,
        async transaction => {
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
        },
        invalidateLocal,
        target
      )

      if (localFailure) {
        throw localFailure
      }
    }).finally(() => {
      ending = null

      if (disposed) {
        control.dispose()
      }
    })

    try {
      clearLocal()
    } catch (error) {
      localFailure = normalizeApiError(error)
    }

    return ending
  }

  function dispose() {
    if (disposed) {
      return
    }

    disposed = true

    try {
      if (ending) {
        control.cancelInspections()
      } else {
        control.dispose()
      }
    } finally {
      clearLocal()
    }
  }

  return Object.assign(coordinator, {
    login,
    logout,
    dispose,
    switchTenant,
    clearTenantContext,

    reconcile: control.reconcile,

    mutate: operation =>
      withCsrf(
        operation.signal,
        tx => sendMutation(operation, tx)
      ),

    getCsrfToken: signal =>
      withCsrf(
        signal,
        () => api.getCsrfToken()
      ),

    signup: (data, signal) =>
      withCsrf(
        signal,
        tx => api.signup(data, undefined, tx.beforePost)
      ),

    verifyEmail: (data, signal) =>
      withCsrf(
        signal,
        tx => api.verifyEmail(data, undefined, tx.beforePost)
      ),

    resendVerificationCode: (data, signal) =>
      withCsrf(
        signal,
        tx => api.resendVerificationCode(
          data,
          undefined,
          tx.beforePost
        )
      ),
  })
}
