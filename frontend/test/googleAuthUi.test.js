import assert from "node:assert/strict"
import { test } from "node:test"
import { googleControls, googleLocale, googleMessage, googleView } from "../src/features/auth/lib/googleAuthUi.js"
import ja from "../src/i18n/locales/ja/common.json" with { type: "json" }
import ko from "../src/i18n/locales/ko/common.json" with { type: "json" }

const idle = { status: "idle", enabled: true }
const ready = { ...idle, status: "ready" }

test("only eligible guests see the enabled section", () => {
  for (const snapshot of [null, { enabled: false }, { ...idle, status: "unavailable" }]) {
    assert.equal(googleView(snapshot, "anonymous"), null)
  }
  for (const owner of ["initializing", "authenticated", "unavailable", "refreshing", "loggingOut"]) {
    assert.equal(googleView(idle, owner), null)
  }
  assert.ok(googleView(idle, "anonymous").prepare)
})

test("only ready has a host and only settled guest attempts allow preparation", () => {
  for (const status of ["idle", "loadingSdk", "acquiringOwnership", "requestingChallenge",
    "ready", "submitting", "settling", "succeeded", "failed", "cancelled", "expired"]) {
    const view = googleView({ ...idle, status }, "anonymous")
    assert.equal(view.ready, status === "ready")
    assert.equal(view.prepare, ["idle", "cancelled", "expired", "failed"].includes(status))
    assert.equal(view.cancel, ["loadingSdk", "acquiringOwnership", "requestingChallenge",
      "ready", "submitting"].includes(status))
    assert.equal(!!view.message, status === "failed")
    if (view.progress) assert.ok(ja.googleAuth[status] && ko.googleAuth[status])
  }
})

test("reload requires settlement and excludes local operations and uncertain owners", () => {
  assert.equal(googleView(idle, "anonymous").reload, false)
  for (const status of ["idle", "failed", "expired", "cancelled", "submitting", "settling", "ready"]) {
    const snapshot = { ...idle, status, reloadRequired: true }
    const view = googleView(snapshot, "anonymous")
    assert.equal(view.prepare, false)
    assert.equal(view.reload, ["idle", "failed", "expired", "cancelled"].includes(status))
    assert.ok(!googleView(snapshot, "authenticating")?.reload)
    assert.ok(!googleView(snapshot, "anonymous", true)?.reload)
    assert.ok(!googleView(snapshot, "unavailable")?.reload)
  }
  const rejected = googleView(idle, "anonymous", false, googleMessage({ kind: "reloadRequired" }))
  assert.ok(rejected.reload && !rejected.prepare && !rejected.message)
})

test("Google rejection guidance uses only known keys in both languages", () => {
  for (const [code, key] of Object.entries({
    AUTH_GOOGLE_CHALLENGE_INVALID: "invalidChallenge", AUTH_GOOGLE_ID_TOKEN_INVALID: "unverified",
    AUTH_GOOGLE_LOGIN_FAILED: "failed", AUTH_EMAIL_ALREADY_EXISTS: "existingEmail",
    AUTH_GOOGLE_ACCOUNT_CONFLICT: "conflict", AUTH_GOOGLE_AUTH_DISABLED: "disabled",
    AUTH_GOOGLE_AUTH_UNAVAILABLE: "unavailable", AUTH_GOOGLE_AUTH_OPERATION_FAILED: "failed",
  })) {
    assert.equal(googleMessage({ code, status: 401 }).key, "googleAuth." + key)
    assert.ok(ja.googleAuth[key] && ko.googleAuth[key])
  }
  assert.deepEqual(googleMessage({ code: "constructor", message: "private", kind: "unknown" }),
    { key: "googleAuth.failed", seconds: null })
})

test("lifecycle failures and existing transport messages remain localized", () => {
  for (const [kind, key] of Object.entries({
    authentication: "disabled", busy: "busy", cancelled: "cancelled", sdk: "sdk", sdkTimeout: "sdk",
    initialization: "sdk", ownership: "unavailable", expired: "expired", reloadRequired: "reloadRequired",
    validation: "invalidResponse", invalidResponse: "invalidResponse", confirmation: "failed", rendering: "rendering",
  })) {
    assert.equal(googleMessage({ kind }).key, "googleAuth." + key)
    assert.ok(ja.googleAuth[key] && ko.googleAuth[key])
  }
  for (const kind of ["network", "timeout"]) assert.equal(googleMessage({ kind }).key, "errors." + kind)
  for (const code of ["AUTH_RATE_LIMIT_EXCEEDED", "AUTH_RATE_LIMIT_UNAVAILABLE", "SECURITY_ACCESS_DENIED",
    "COMMON_VALIDATION_FAILED", "COMMON_MALFORMED_JSON", "AUTH_REFRESH_TOKEN_OPERATION_FAILED",
    "AUTH_REFRESH_TOKEN_UNAVAILABLE", "COMMON_INTERNAL_SERVER_ERROR"]) {
    assert.match(googleMessage({ code }).key, /^errors\.(auth|security|common)\./)
  }
})

test("Retry-After accepts only normalized positive safe seconds", () => {
  for (const value of [0, -1, 1.5, "5", NaN, Infinity, 2 ** 53, null]) {
    assert.equal(googleMessage({ retryAfterSeconds: value }).seconds, null)
  }
  assert.deepEqual(googleMessage({ code: "AUTH_RATE_LIMIT_EXCEEDED", retryAfterSeconds: 73 }),
    { key: "errors.auth.rateLimitExceeded", seconds: 73 })
})

test("Japanese fallback, supported variants and matching translation placeholders", () => {
  for (const language of ["ko", "ko-KR"]) assert.equal(googleLocale(language), "ko")
  for (const language of ["ja", "ja-JP", "en", null, undefined]) assert.equal(googleLocale(language), "ja")
  assert.deepEqual(Object.keys(ja.googleAuth).sort(), Object.keys(ko.googleAuth).sort())
  for (const [key, value] of Object.entries(ja.googleAuth)) {
    assert.ok(value.trim() && ko.googleAuth[key].trim())
    assert.deepEqual(value.match(/{{\w+}}/g), ko.googleAuth[key].match(/{{\w+}}/g))
  }
})

test("explicit preparation deduplicates clicks and retains cancellation through ready and submission", async () => {
  let snapshot = idle
  const signals = []
  const renders = []
  const controls = googleControls({
    getSnapshot: () => snapshot,
    prepare(signal) { signals.push(signal) },
    renderButton(...args) { renders.push(args); return true },
  }, () => {})
  assert.equal(signals.length, 0)
  await Promise.all([controls.prepare(idle), controls.prepare(idle)])
  snapshot = ready
  const element = {}
  controls.render(ready, element, "ko-KR")
  controls.render(ready, element, "ja")
  assert.deepEqual(renders, [[element, "ko"]])
  assert.equal(signals.length, 1)
  snapshot = { ...idle, status: "submitting" }
  assert.equal(signals[0].aborted, false)
  controls.cancel()
  assert.equal(signals[0].aborted, true)
})

test("old cleanup and late rejection cannot affect a replacement", async () => {
  const deferred = Promise.withResolvers()
  const signals = []
  const reports = []
  const google = {
    getSnapshot: () => idle,
    prepare(signal) { signals.push(signal); return deferred.promise },
  }
  const old = googleControls(google, value => reports.push(value))
  const next = googleControls(google, () => {})
  const first = old.prepare(idle)
  old.cancel()
  const second = next.prepare(idle)
  old.cancel()
  deferred.reject(new Error("private"))
  await Promise.all([first, second])
  assert.deepEqual(reports, [null])
  assert.deepEqual(signals.map(signal => signal.aborted), [true, false])
})

test("only rejection without snapshot publication needs a separate error", async () => {
  for (const publish of [false, true]) {
    let snapshot = idle
    const reports = []
    const controls = googleControls({
      getSnapshot: () => snapshot,
      async prepare() {
        if (publish) snapshot = { ...idle, status: "failed" }
        throw { kind: "busy" }
      },
    }, value => reports.push(value))
    await controls.prepare(idle)
    assert.deepEqual(reports, publish ? [null] : [null, { snapshot: idle, message: googleMessage({ kind: "busy" }) }])
  }
})

test("refused rendering retires the scoped signal without a loop", async () => {
  let signal
  let renders = 0
  let failure
  let snapshot = idle
  const controls = googleControls({
    getSnapshot: () => snapshot,
    prepare(value) { signal = value; snapshot = ready },
    renderButton() { renders++; return false },
  }, value => { failure = value })
  await controls.prepare(idle)
  controls.render(ready, {}, "ja")
  controls.render(ready, {}, "ja")
  assert.ok(signal.aborted)
  assert.equal(renders, 1)
  const view = googleView(ready, "anonymous", false, failure.message)
  assert.equal(view.message.key, "googleAuth.rendering")
  assert.equal(view.ready, false)
})
