import { getApiErrorKey } from "../../../api/errorMessages.js"

const codes = new Map([
  ["AUTH_GOOGLE_CHALLENGE_INVALID", "invalidChallenge"],
  ["AUTH_GOOGLE_ID_TOKEN_INVALID", "unverified"],
  ["AUTH_GOOGLE_LOGIN_FAILED", "failed"],
  ["AUTH_EMAIL_ALREADY_EXISTS", "existingEmail"],
  ["AUTH_GOOGLE_ACCOUNT_CONFLICT", "conflict"],
  ["AUTH_GOOGLE_AUTH_DISABLED", "disabled"],
  ["AUTH_GOOGLE_AUTH_UNAVAILABLE", "unavailable"],
  ["AUTH_GOOGLE_AUTH_OPERATION_FAILED", "failed"],
])

const kinds = new Map([
  ["authentication", "disabled"], ["busy", "busy"], ["cancelled", "cancelled"],
  ["sdk", "sdk"], ["sdkTimeout", "sdk"], ["initialization", "sdk"],
  ["ownership", "unavailable"], ["expired", "expired"], ["reloadRequired", "reloadRequired"],
  ["validation", "invalidResponse"], ["invalidResponse", "invalidResponse"],
  ["confirmation", "failed"], ["rendering", "rendering"],
])

export function googleMessage(error) {
  const code = codes.get(error?.code)
  const api = getApiErrorKey(error)
  const kind = kinds.get(error?.kind)
  const seconds = error?.retryAfterSeconds
  let key = api
  if (code) key = `googleAuth.${code}`
  else if (kind && !error?.status) key = `googleAuth.${kind}`
  else if (api === "errors.unknown") key = "googleAuth.failed"
  return { key, seconds: Number.isSafeInteger(seconds) && seconds > 0 ? seconds : null }
}

export function googleLocale(language) {
  return /^ko(-|$)/i.test(language) ? "ko" : "ja"
}

export function googleView(snapshot, owner, localBusy, rejection) {
  if (!snapshot?.enabled || snapshot.status === "unavailable" ||
    !["anonymous", "authenticating"].includes(owner)) return null

  const { status, error } = snapshot
  const settled = ["idle", "failed", "cancelled", "expired"].includes(status)
  const eligible = owner === "anonymous" && !localBusy
  const message = rejection ?? (status === "failed" ? googleMessage(error) : null)
  const reload = snapshot.reloadRequired || message?.key === "googleAuth.reloadRequired"
  // A successful snapshot can remain after a subsequent logout.
  const canReload = eligible && reload && (settled || status === "succeeded")
  if (!eligible && settled && !message && status === "idle") return null
  return {
    prepare: eligible && settled && !reload,
    ready: status === "ready" && !message,
    cancel: !message && ["loadingSdk", "acquiringOwnership", "requestingChallenge", "ready", "submitting"].includes(status),
    reload: canReload,
    progress: message || ["idle", "failed", "succeeded"].includes(status) ? null : `googleAuth.${status}`,
    message: message?.key === "googleAuth.reloadRequired" ? null : message,
  }
}

// Keep the signal after readiness. Only the lifecycle knows when the attempt ends.
export function googleControls(google, report) {
  let controller
  let pending
  let target
  function cancel(reason) {
    controller?.abort(reason)
    target = null
    controller = null
    pending = null
  }
  return {
    cancel,
    async prepare(snapshot) {
      if (pending || google.getSnapshot() !== snapshot) return
      cancel()
      report(null)
      const current = new AbortController()
      controller = current
      pending = current
      try {
        await google.prepare(current.signal)
      } catch (error) {
        // Published failures already have a snapshot. Only surface early rejections here.
        if (controller === current && google.getSnapshot() === snapshot) {
          report({ snapshot, message: googleMessage(error) })
        }
      } finally {
        if (pending === current) pending = null
      }
    },
    render(snapshot, element, language) {
      if (!controller || target === element || google.getSnapshot() !== snapshot) return
      target = element
      if (!google.renderButton(element, googleLocale(language)) && google.getSnapshot() === snapshot) {
        cancel("rendering")
        if (google.getSnapshot() === snapshot) {
          report({ snapshot, message: googleMessage({ kind: "rendering" }) })
        }
      }
    },
  }
}
