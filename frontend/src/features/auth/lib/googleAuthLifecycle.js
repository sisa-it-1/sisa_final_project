import { ApiError } from "../../../api/errors.js"
import { getGoogleAuthConfig } from "./googleAuthConfig.js"
import { googleSdkNeedsReload, loadGoogleSdk } from "./googleSdk.js"

const lockName = "tsunagu-work.google.attempt"
const initialized = Symbol.for("tsunagu-work.google.initialized")
const preparationMs = 30000

// Match GoogleIdTokenVerifier's wire format only. Never interpret claims here.
export function validGoogleCredential(credential) {
  return typeof credential === "string" && credential.length <= 8192 &&
    /^[\w-]+\.[\w-]+\.[\w-]+$/.test(credential)
}

// Never accept structural proof of ownership, even at the transport boundary.
// Entries exist only between the lock-time check and the single API call.
const requests = new WeakMap()

export function takeGoogleRequest(ticket, kind) {
  const request = requests.get(ticket)
  if (!request || request.kind !== kind) throw new ApiError("authentication")
  requests.delete(ticket)
  return request
}

function failureOf(error, stage) {
  if (!(error instanceof ApiError)) return new ApiError(stage)
  const { kind, status, code, retryAfterSeconds } = error
  const fieldErrors = error.fieldErrors.filter(({ field }) => field === "credential")
    .map(() => Object.freeze({ field: "credential" }))
  return new ApiError(kind, { status, code, retryAfterSeconds, fieldErrors: Object.freeze(fieldErrors) })
}

function removeButton(attempt) {
  const button = attempt.button
  attempt.button = null
  attempt.host = null
  try {
    button?.remove()
  } catch {
    // Revoking callback eligibility never depends on DOM cleanup.
  }
}

// GIS may retain its callback for the page lifetime, even after HMR.
function revocableCallback(receive) {
  return {
    invoke: response => receive?.(response),
    revoke() { receive = null },
  }
}

// The document retains only a one-way marker. GIS does not identify the popup
// that produced a response after page-wide configuration has been replaced.
export function createGoogleAuthLifecycle({ browser, env }, auth) {
  const document = browser.document
  const config = getGoogleAuthConfig({ browser, env })
  const listeners = new Set()
  let active = null
  let disposed = false

  function needsReload() {
    return Boolean(document?.[initialized]) || Boolean(config && googleSdkNeedsReload(browser))
  }

  let snapshot = Object.freeze({
    status: config ? "idle" : "unavailable", enabled: Boolean(config),
    reloadRequired: needsReload(), expiresAt: null, error: null,
  })

  function publish(status, error = null) {
    snapshot = Object.freeze({
      status, enabled: Boolean(config) && !disposed,
      reloadRequired: !active && needsReload(),
      expiresAt: status === "ready" ? active.expiresAt : null,
      error: error && Object.freeze(error),
    })
    for (const listener of listeners) {
      try {
        listener()
      } catch {
        // Observers cannot interrupt ownership or transport settlement.
      }
    }
  }

  function retire(attempt, reason = new ApiError("cancelled")) {
    if (active !== attempt || attempt.retired || attempt.committed) return
    attempt.retired = reason
    attempt.callback?.revoke()
    clearTimeout(attempt.timer)
    removeButton(attempt)
    attempt.controller.abort()
    attempt.stop.resolve()
    publish("settling")
  }

  function validate(attempt) {
    if (attempt.retired) throw attempt.retired
    if (disposed || active !== attempt || (attempt.challenge && !attempt.held) || attempt.generation !== auth.generation() ||
      document !== browser.document || config.clientId !== getGoogleAuthConfig({ browser, env })?.clientId) {
      throw new ApiError("cancelled")
    }
    if (attempt.dispatched) return
    const now = Date.now()
    const elapsed = browser.performance.now()
    if (!Number.isSafeInteger(now) || !Number.isSafeInteger(attempt.expiresAt) ||
      !Number.isFinite(elapsed) || !Number.isFinite(attempt.deadline) ||
      now < attempt.lastTime || elapsed < attempt.lastTick ||
      now >= attempt.expiresAt || elapsed >= attempt.deadline) {
      throw new ApiError(attempt.challenge ? "expired" : "timeout")
    }
    attempt.lastTime = now
    attempt.lastTick = elapsed
  }

  function validateTarget(attempt, record) {
    validate(attempt)
    if (record?.revision !== attempt.revision || record?.epoch !== attempt.epoch ||
      ["pending", "uncertain", "unavailable"].includes(auth.control.status)) {
      throw new ApiError("cancelled")
    }
  }

  function guest(attempt) {
    auth.control.reconcile()
    validateTarget(attempt, auth.control.capture())
    auth.requireGuest(attempt.controller.signal)
  }

  function check() {
    const attempt = active
    if (!attempt || attempt.retired || attempt.dispatched) return
    try {
      if (attempt.consumed) validate(attempt)
      else validateTarget(attempt, auth.control.capture())
    } catch (error) {
      retire(attempt, failureOf(error, "cancelled"))
    }
  }

  function validHost(element) {
    return element instanceof browser.HTMLDivElement && element.ownerDocument === document &&
      element.isConnected && element.hasAttribute("data-google-button")
  }

  function receive(attempt, response) {
    if (active !== attempt || !attempt.held || attempt.retired || attempt.consumed ||
      snapshot.status !== "ready" || !attempt.button) return

    // Reserve synchronously, even before reading properties of the GIS object.
    attempt.consumed = true
    attempt.callback.revoke()
    attempt.stage = "callback"
    try {
      if (!validHost(attempt.host) || !attempt.button.isConnected || attempt.button.parentNode !== attempt.host) {
        throw new ApiError("cancelled")
      }
      removeButton(attempt)
      guest(attempt)
      if (!response || typeof response !== "object" || Array.isArray(response)) throw new ApiError("validation")
      let credential = Object.getOwnPropertyDescriptor(response, "credential")?.value
      if (!validGoogleCredential(credential)) throw new ApiError("validation")
      attempt.stage = "login"
      publish("submitting")
      guest(attempt)
      const ticket = Object.freeze({})
      const guards = {
        check: () => guest(attempt),
        beforePending(record) {
          validateTarget(attempt, record)
          requests.set(ticket, { kind: "login", credential })
          credential = null
        },
        committed() { attempt.committed = true },
        beforePost() {
          // Session Control has now checked its own new pending record.
          validate(attempt)
          attempt.dispatched = true
          clearTimeout(attempt.timer)
        },
      }
      attempt.login = auth.submit(ticket, attempt.controller.signal, guards)
        .finally(() => requests.delete(ticket))
      attempt.stop.resolve()
    } catch (error) {
      retire(attempt, failureOf(error, "validation"))
    }
    // GIS need not await this. The lifecycle observes both outcomes itself.
    return attempt.finished.promise
  }

  async function requestChallenge(attempt, sdk) {
    guest(attempt)
    if (document[initialized]) throw new ApiError("reloadRequired")
    publish("requestingChallenge")
    guest(attempt)
    let started
    const challenge = await auth.challenge(attempt.controller.signal, (record, dispatch) => {
      validateTarget(attempt, record)
      started = attempt.lastTick
      const ticket = Object.freeze({})
      requests.set(ticket, {
        kind: "challenge",
        beforePost() {
          validateTarget(attempt, auth.control.capture())
          dispatch()
        },
      })
      return ticket
    })
    guest(attempt)
    clearTimeout(attempt.timer)
    attempt.challenge = true
    attempt.expiresAt = challenge.expiresAt
    attempt.deadline = started + challenge.expiresIn * 1000
    validate(attempt)
    attempt.timer = setTimeout(() => retire(attempt, new ApiError("expired")),
      Math.min(attempt.expiresAt - attempt.lastTime, attempt.deadline - attempt.lastTick))

    initialize(attempt, sdk, challenge.nonce)
  }

  function initialize(attempt, sdk, nonce) {
    attempt.stage = "initialization"
    guest(attempt)
    if (document[initialized]) throw new ApiError("reloadRequired")
    Object.defineProperty(document, initialized, { value: true })
    attempt.callback = revocableCallback(response => receive(attempt, response))
    sdk.initialize({
      client_id: config.clientId, nonce,
      callback: attempt.callback.invoke,
      ux_mode: "popup", auto_select: false, button_auto_select: false,
    })
    guest(attempt)
    attempt.sdk = sdk
  }

  async function run(attempt) {
    publish("loadingSdk")
    guest(attempt)
    const loading = loadGoogleSdk({ browser, env }).catch(error => {
      throw new ApiError(error?.timedOut ? "sdkTimeout" : "sdk")
    })
    const sdk = await Promise.race([loading, attempt.stop.promise])
    guest(attempt)
    attempt.stage = "ownership"
    publish("acquiringOwnership")
    guest(attempt)
    // ifAvailable cannot be combined with signal. A delayed grant must
    // check retirement before touching CSRF, even after an HMR handoff.
    const request = browser.navigator.locks.request(lockName, { mode: "exclusive", ifAvailable: true }, async lock => {
      if (lock === null) throw new ApiError("busy")
      if (lock?.name !== lockName || lock.mode !== "exclusive") throw new ApiError("ownership")
      validate(attempt)
      attempt.held = true
      attempt.stage = "challenge"
      try {
        await requestChallenge(attempt, sdk)
        guest(attempt)
        attempt.stage = "selection"
        publish("ready")
        if (!attempt.retired) attempt.ready.resolve()
        await attempt.stop.promise
        // Never race a dispatched transaction against cancellation or expiry.
        await attempt.login
      } finally {
        attempt.held = false
      }
    })
    // Only a not-yet-granted request may outlive the attempt. Once granted,
    // cancellation waits for the lock callback (including transport) to drain.
    const stopped = attempt.stop.promise.then(() => attempt.held ? request : undefined)
    await Promise.race([request, stopped])
    if (!attempt.retired && !attempt.dispatched) throw new ApiError("ownership")
  }

  function finish(attempt, failure = attempt.retired) {
    clearTimeout(attempt.timer)
    attempt.callback?.revoke()
    attempt.signal?.removeEventListener("abort", attempt.cancel)
    removeButton(attempt)
    attempt.sdk = null
    attempt.login = null
    attempt.signal = null
    active = null
    if (failure) {
      const status = failure.kind === "cancelled" || failure.kind === "expired" ? failure.kind : "failed"
      failure = failureOf(failure, attempt.stage)
      failure.phase = attempt.stage
      publish(status, failure)
      attempt.ready.reject(failure)
      attempt.finished.reject(failure)
    } else {
      publish("succeeded")
      attempt.finished.resolve()
    }
  }

  async function prepare(signal) {
    if (signal !== undefined && !(signal instanceof AbortSignal)) throw new ApiError("validation")
    if (disposed || signal?.aborted) throw new ApiError("cancelled")
    if (active) throw new ApiError("busy")
    if (!config || !document || typeof browser.performance?.now !== "function" ||
      typeof browser.navigator?.locks?.request !== "function") throw new ApiError("authentication")
    auth.control.reconcile()
    auth.requireGuest(signal)
    if (["pending", "unavailable", "uncertain"].includes(auth.control.status)) throw new ApiError("authentication")
    if (active) throw new ApiError("busy")
    if (needsReload()) throw new ApiError("reloadRequired")
    const target = auth.control.capture()
    const lastTime = Date.now()
    const lastTick = browser.performance.now()
    const attempt = {
      lastTime, lastTick,
      generation: auth.generation(), epoch: target?.epoch, revision: target?.revision,
      stage: "sdk", controller: new AbortController(), signal,
      ready: Promise.withResolvers(), stop: Promise.withResolvers(), finished: Promise.withResolvers(),
      expiresAt: lastTime + preparationMs, deadline: lastTick + preparationMs,
    }
    attempt.finished.promise.catch(() => {})
    // Abort publishes settling synchronously. Retain only this known UI failure,
    // never arbitrary caller-supplied abort details.
    attempt.cancel = () => {
      const rendering = snapshot.status === "ready" && signal.reason === "rendering"
      retire(attempt, rendering ? new ApiError("rendering") : undefined)
    }
    signal?.addEventListener("abort", attempt.cancel, { once: true })
    active = attempt
    attempt.timer = setTimeout(() => retire(attempt, new ApiError("timeout")), preparationMs)
    run(attempt).then(
      () => finish(attempt),
      error => {
        const failure = error instanceof ApiError ? error : new ApiError(attempt.stage)
        finish(attempt, failure.kind === "cancelled" ? attempt.retired ?? failure : failure)
      },
    )
    return attempt.ready.promise
  }

  function renderButton(element, locale = "ja") {
    const attempt = active
    if (!attempt || snapshot.status !== "ready" || attempt.consumed || attempt.retired) return false
    try {
      guest(attempt)
      if (!validHost(element) || !["ja", "ko"].includes(locale)) return false
      if (attempt.button) return attempt.host === element && attempt.button.parentNode === element
      if (element.hasChildNodes()) return false
      const button = document.createElement("div")
      attempt.host = element
      attempt.button = button
      element.appendChild(button)
      guest(attempt)
      attempt.stage = "rendering"
      attempt.sdk.renderButton(button, { type: "standard", theme: "outline", size: "large", locale })
      if (!attempt.consumed) attempt.stage = "selection"
      return !attempt.retired
    } catch (error) {
      retire(attempt, failureOf(error, "rendering"))
      return false
    }
  }

  function cancel() {
    if (active) retire(active)
  }

  return {
    actions: Object.freeze({
      prepare, cancel, renderButton,
      getSnapshot: () => snapshot,
      subscribe(listener) {
        if (!disposed) listeners.add(listener)
        return () => listeners.delete(listener)
      },
    }),
    check,
    invalidate() {
      if (!active?.consumed) cancel()
    },
    whenSettled() {
      if (active && snapshot.status !== "ready") return active.finished.promise.catch(() => {})
    },
    dispose() {
      disposed = true
      listeners.clear()
      cancel()
      if (!active) publish("unavailable")
    },
  }
}
