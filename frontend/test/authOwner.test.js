import assert from "node:assert/strict"
import { getEventListeners } from "node:events"
import { test } from "node:test"
import { setImmediate } from "node:timers/promises"
import { QueryClient } from "@tanstack/react-query"
import { requestLogout } from "../src/features/auth/lib/logoutPresentation.js"
import { configuredOrigin, development, production, setDockerNginxPort, setPublicOrigin } from "./authOriginFixture.js"
import {
  createAuthOwner, credentials, login, now, origin, pause, record, rotation, setup, tokens, user,
} from "./authOwnerFixture.js"

test("StrictMode-style subscription replay and remount share one initialization", async t => {
  const env = setup(t)
  const owner = env.open()
  const updates = []
  const unsubscribe = owner.subscribe(() => updates.push("obsolete"))
  const init = owner.initialize()
  unsubscribe()
  const off = owner.subscribe(() => updates.push(owner.getSnapshot().status))
  assert.equal(owner.initialize(), init)
  assert.equal(owner.getSnapshot().status, "initializing")
  await init
  off()
  await owner.initialize()
  assert.deepEqual(updates, ["authenticated"])
  assert.equal(owner.getSnapshot().user.displayName, "Verified")
  assert.equal(owner.getSnapshot().expiresAt, now + 120000)
  assert.deepEqual(env.calls, rotation)
  assert.equal(env.locks.length, 1)
  assert.deepEqual(Object.keys(owner.getSnapshot()).sort(), [
    "expired", "expiresAt", "scope", "status", "tenantId", "user",
  ])
})

for (const [state, status, notice] of [
  ["missing", "anonymous", null],
  ["blocked", "anonymous", "auth.restoreFailed"],
  ["uncertain", "unavailable", "auth.uncertain"],
  ["pending", "unavailable", "auth.uncertain"],
  ["corrupt", "unavailable", "auth.unavailable"],
]) {
  test(`${state} cannot start automatic cookie rotation`, async t => {
    const env = setup(t, state === "missing" ? null : { ...record, state })
    const owner = env.open()
    await owner.initialize()
    env.resume()
    t.mock.timers.tick(600000)
    assert.equal(owner.getSnapshot().status, status)
    assert.equal(owner.getSnapshot().notice, notice)
    assert.deepEqual(env.calls, [])
    if (status === "unavailable") {
      await assert.rejects(owner.actions.signIn(credentials))
      await assert.rejects(owner.actions.signup(credentials))
      assert.deepEqual(env.calls, [])
    } else {
      await owner.actions.signIn(credentials)
      assert.equal(owner.getSnapshot().status, "authenticated")
      assert.deepEqual(env.calls, login)
    }
  })
}

test("uncertain transport outcome survives teardown, reload, time and explicit login", async t => {
  const env = setup(t)
  const owner = env.open()
  env.replies.refresh = () => { throw new TypeError("Failed to fetch") }
  await owner.initialize()
  assert.equal(owner.getSnapshot().notice, "auth.uncertain")
  await owner.dispose()
  const next = env.open()
  await next.initialize()
  t.mock.timers.tick(600000)
  env.resume()
  await assert.rejects(next.actions.signIn(credentials))
  assert.equal(env.read().state, "uncertain")
  assert.deepEqual(env.calls, ["csrf", "refresh"])
})

test("a new owner after reload restores independently through the same epoch", async t => {
  const env = setup(t)
  const first = env.open()
  await first.initialize()
  const next = env.open()
  await next.initialize(first.dispose())
  const current = tokens.getAccessToken()
  await first.dispose()
  assert.ok(current && current === tokens.getAccessToken())
  assert.equal(next.getSnapshot().status, "authenticated")
  assert.equal(env.read().epoch, record.epoch)
  assert.deepEqual(env.calls, [...rotation, ...rotation])
})

for (const phase of ["queued", "refresh", "me", "login"]) {
  test(`disposal during ${phase} drains before replacement and cannot erase its token`, async t => {
    const env = setup(t, phase === "login" ? null : record)
    const gate = pause()
    const old = env.open()
    if (phase === "queued") env.beforeGrant = gate.wait
    else env.replies[phase] = gate.wait
    if (phase === "login") {
      await old.initialize()
    }
    const operation = phase === "login"
      ? assert.rejects(old.actions.signIn(credentials), { kind: "cancelled" })
      : old.initialize()
    await gate.started
    let changes = 0
    old.subscribe(() => changes++)
    const next = env.open()
    const init = next.initialize(old.dispose())
    assert.equal(next.getSnapshot().status, "initializing")
    assert.equal(env.calls.filter(path => path === "login" || path === "refresh").length, phase === "queued" ? 0 : 1)
    gate.release()
    await Promise.all([init, operation])
    if (phase !== "queued") await next.actions.signIn(credentials)
    const current = tokens.getAccessToken()
    assert.ok(current)
    await old.dispose()
    old.checkSession()
    assert.equal(changes, 0)
    assert.ok(tokens.getAccessToken() === current)
    assert.equal(next.getSnapshot().status, "authenticated")
    if (phase === "queued") assert.deepEqual(env.calls, rotation)
  })
}

test("non-persisted pagehide removes timers and all browser listeners", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  const { browser } = env
  browser.dispatchEvent(Object.assign(new Event("pagehide"), { persisted: true }))
  assert.ok(tokens.getAccessToken())
  browser.dispatchEvent(new Event("pagehide"))
  for (const type of ["storage", "focus", "pageshow", "pagehide"]) {
    assert.equal(getEventListeners(browser, type).length, 0)
  }
  assert.equal(getEventListeners(browser.document, "visibilitychange").length, 0)
  assert.equal(tokens.getAccessToken(), null)
  t.mock.timers.tick(180000)
  env.resume()
  assert.deepEqual(env.calls, rotation)
})

test("timer, focus, pageshow and visibility share a flight and hide content at expiry", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  const gate = pause()
  env.replies.refresh = gate.wait
  t.mock.timers.tick(89999)
  assert.equal(owner.getSnapshot().status, "authenticated")
  t.mock.timers.tick(1)
  env.resume()
  await gate.started
  assert.equal(owner.getSnapshot().status, "refreshing")
  assert.ok(owner.getSnapshot().user)
  t.mock.timers.tick(30000)
  assert.equal(owner.getSnapshot().user, null)
  assert.equal(owner.getSnapshot().status, "refreshing")
  gate.release()
  await owner.whenSettled()
  assert.equal(owner.getSnapshot().status, "authenticated")
  assert.deepEqual(env.calls, [...rotation, ...rotation])
})

test("a hidden tab suspends renewal and checks the session on resumption", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.browser.document.hidden = true
  t.mock.timers.tick(200000)
  env.resume()
  assert.equal(owner.getSnapshot().user, null)
  assert.deepEqual(env.calls, rotation)
  env.browser.document.hidden = false
  env.resume()
  await owner.whenSettled()
  assert.deepEqual(env.calls, [...rotation, ...rotation])
})

for (const [lifetime, due] of [[1, 5000], [20, 10000], [900, 870000]]) {
  test(`${lifetime}s token renews only at the bounded deadline`, async t => {
    const env = setup(t)
    env.expiresIn = lifetime
    const owner = env.open()
    await owner.initialize()
    t.mock.timers.tick(due - 1)
    env.resume()
    await owner.whenSettled()
    assert.deepEqual(env.calls, rotation)
    t.mock.timers.tick(1)
    await owner.whenSettled()
    assert.deepEqual(env.calls, [...rotation, ...rotation])
  })
}

for (const initial of [true, false]) {
  test(`${initial ? "restoration" : "renewal"} preserves Retry-After without automatic retries`, async t => {
    const env = setup(t)
    const owner = env.open()
    if (!initial) await owner.initialize()
    env.replies.refresh = () => Response.json({ code: "AUTH_RATE_LIMIT_EXCEEDED" },
      { status: 429, headers: { "Retry-After": "31" } })
    if (initial) await owner.initialize()
    else t.mock.timers.tick(90000)
    await owner.whenSettled()
    const snapshot = owner.getSnapshot()
    assert.equal(snapshot.status, "anonymous")
    assert.equal(snapshot.notice, initial ? "auth.restoreFailed" : "auth.renewFailed")
    assert.equal(snapshot.seconds, 31)
    t.mock.timers.tick(3600000)
    env.resume()
    await owner.initialize()
    assert.equal(env.calls.length, initial ? 2 : 5)
  })
}

test("same-session renewal retains cached data and an epoch change clears it immediately", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.client.setQueryData(["private"], "first")
  t.mock.timers.tick(90000)
  await owner.whenSettled()
  env.change("refresh")
  env.notify()
  env.notify()
  assert.equal(owner.getSnapshot().logoutNotice, undefined)
  assert.equal(env.client.getQueryData(["private"]), "first")
  assert.equal(owner.getSnapshot().status, "authenticated")
  env.change("login")
  env.notify()
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.equal(owner.getSnapshot().notice, "auth.changed")
  assert.equal(owner.getSnapshot().logoutNotice, undefined)
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.client.getQueryData(["private"]), undefined)
  t.mock.timers.tick(180000)
  env.resume()
  assert.deepEqual(env.calls, [...rotation, ...rotation])
})

test("refresh restores the verified tenant context and drops cached data when it changes", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  assert.equal(owner.getSnapshot().scope, "ACCOUNT")
  assert.equal(owner.getSnapshot().tenantId, null)
  env.client.setQueryData(["old-context"], "old")
  env.replies.refresh = () => Response.json({
    user, accessToken: "other.test.value", tokenType: "Bearer", expiresIn: 120,
    scope: "TENANT", tenantId: "9223372036854775807",
  })
  t.mock.timers.tick(90000)
  await owner.whenSettled()
  assert.equal(owner.getSnapshot().scope, "TENANT")
  assert.equal(owner.getSnapshot().tenantId, "9223372036854775807")
  assert.equal(env.client.getQueryData(["old-context"]), undefined)
})

const selection = ["csrf", "tenant-context", "me"]
const selectedToken = "selected.access.value"

function selectedTenant(tenantId) {
  return Response.json({
    accessToken: selectedToken, tokenType: "Bearer", expiresIn: 120, user, scope: "TENANT", tenantId,
  })
}

test("a changed refresh context cancels old reads and queued writes before using the new token", async t => {
  const env = setup(t)
  env.replies.refresh = () => selectedTenant("101")
  const owner = env.open()
  await owner.initialize()
  const oldResponse = pause()
  const refreshResponse = pause()
  const dispatched = []
  env.business = async request => {
    const path = new URL(request.url).pathname
    dispatched.push([request.method, path])
    if (path.endsWith("/old-context")) await oldResponse.wait()
    return Response.json({ ok: true })
  }
  const oldRead = assert.rejects(owner.protectedApi.get("/fixtures/old-context"), { kind: "cancelled" })
  await oldResponse.started
  env.replies.refresh = async () => {
    await refreshResponse.wait()
    return selectedTenant("102")
  }
  t.mock.timers.tick(90000)
  await refreshResponse.started
  const oldWrite = assert.rejects(owner.protectedApi.patch("/fixtures/queued", { name: "old" }), {
    kind: "cancelled",
  })
  refreshResponse.release()
  await owner.whenSettled()
  oldResponse.release()
  await Promise.all([oldRead, oldWrite])
  assert.equal(owner.getSnapshot().tenantId, "102")
  assert.deepEqual(dispatched, [["GET", "/api/fixtures/old-context"]])
  assert.deepEqual(await owner.protectedApi.get("/fixtures/new-context"), { ok: true })
})

test("company selection sends a string ID, verifies Me and invalidates the old context", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  const tenantId = "9223372036854775807"
  const original = tokens.getAccessToken()
  env.client.setQueryData(["old-context"], "old")
  env.replies["tenant-context"] = async request => {
    assert.equal(request.method, "POST")
    assert.equal(request.headers.get("Authorization"), "Bearer " + original.accessToken)
    assert.deepEqual(await request.json(), { tenantId })
    assert.equal(request.credentials, "same-origin")
    return selectedTenant(tenantId)
  }
  env.replies.me = request => {
    assert.equal(request.headers.get("Authorization"), "Bearer " + selectedToken)
    assert.equal(owner.getSnapshot().scope, "ACCOUNT")
    return Response.json(user)
  }
  await owner.actions.selectTenant(tenantId)
  assert.equal(owner.getSnapshot().tenantId, tenantId)
  assert.equal(owner.getSnapshot().scope, "TENANT")
  assert.equal(env.client.getQueryData(["old-context"]), undefined)
  assert.equal(tokens.getAccessToken().accessToken, selectedToken)
  assert.equal(env.read().epoch, record.epoch)
  assert.equal(env.read().contextChange, env.read().operation)
  assert.equal(Object.hasOwn(env.read(), "tenantId"), false)
  assert.deepEqual(env.calls, [...rotation, ...selection])
})

test("membership rejection keeps the current company, token and cache", async t => {
  const env = setup(t)
  env.replies.refresh = () => selectedTenant("101")
  const owner = env.open()
  await owner.initialize()
  env.client.setQueryData(["old-context"], "old")
  const original = tokens.getAccessToken()
  env.replies["tenant-context"] = () =>
    Response.json({ code: "ORG_MEMBERSHIP_REQUIRED" }, { status: 403 })
  await assert.rejects(owner.actions.selectTenant("102"), { code: "ORG_MEMBERSHIP_REQUIRED" })
  assert.equal(owner.getSnapshot().tenantId, "101")
  assert.equal(tokens.getAccessToken(), original)
  assert.equal(env.client.getQueryData(["old-context"]), "old")
  assert.equal(env.read().state, "ready")
  assert.deepEqual(env.calls, [...rotation, "csrf", "tenant-context"])
})

test("company list can reload as soon as the selected context is published", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.replies["tenant-context"] = () => selectedTenant("101")
  env.business = request => {
    assert.equal(request.headers.get("Authorization"), "Bearer " + selectedToken)
    return Response.json({ items: [{ tenantId: "101" }] })
  }
  let reload
  owner.subscribe(() => {
    if (owner.getSnapshot().tenantId === "101") reload = owner.protectedApi.get("/fixtures/company-list")
  })
  await owner.actions.selectTenant("101")
  assert.deepEqual(await reload, { items: [{ tenantId: "101" }] })
})

test("a lost selection response blocks the session without retry", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.replies["tenant-context"] = () => { throw new TypeError("Failed to fetch") }
  await assert.rejects(owner.actions.selectTenant("102"), { kind: "network" })
  assert.equal(owner.getSnapshot().notice, "auth.uncertain")
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.read().state, "uncertain")
  assert.deepEqual(env.calls, [...rotation, "csrf", "tenant-context"])
})

test("selection respects Retry-After without replaying the request", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.replies["tenant-context"] = () => Response.json(
    { code: "AUTH_RATE_LIMIT_EXCEEDED" }, { status: 429, headers: { "Retry-After": "5" } },
  )
  await assert.rejects(owner.actions.selectTenant("101"), { status: 429, retryAfterSeconds: 5 })
  await assert.rejects(owner.actions.selectTenant("101"), { status: 429, retryAfterSeconds: 5 })
  assert.deepEqual(env.calls, [...rotation, "csrf", "tenant-context"])
  t.mock.timers.tick(5000)
  env.replies["tenant-context"] = () => selectedTenant("101")
  await owner.actions.selectTenant("101")
  assert.equal(owner.getSnapshot().tenantId, "101")
})

test("another tab discards its old context even if it missed the selection notification", async t => {
  const env = setup(t)
  const first = env.open()
  await first.initialize()
  const secondCache = new QueryClient()
  const secondTokens = await import("../src/features/auth/lib/accessToken.js?tenantSelectionTab")
  const second = createAuthOwner(secondCache, { origin, browser: env.browser, tokens: secondTokens })
  t.after(() => second.dispose())
  await second.initialize()
  secondCache.setQueryData(["old-context"], "old")
  // Suppress storage broadcasts so reconciliation is the first observation.
  const notify = env.browser.BroadcastChannel.prototype.postMessage
  t.mock.method(env.browser.BroadcastChannel.prototype, "postMessage", () => {})
  env.replies["tenant-context"] = () => selectedTenant("101")
  await first.actions.selectTenant("101")
  assert.equal(second.getSnapshot().scope, "ACCOUNT")
  assert.equal(secondCache.getQueryData(["old-context"]), "old")
  t.mock.method(env.browser.BroadcastChannel.prototype, "postMessage", notify)
  second.checkSession()
  assert.equal(second.getSnapshot().user, null)
  assert.equal(secondTokens.getAccessToken(), null)
  assert.equal(secondCache.getQueryData(["old-context"]), undefined)
  assert.equal(first.getSnapshot().tenantId, "101")
})

test("an unexpected tenant ID in the selection response is never adopted", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.replies["tenant-context"] = () => selectedTenant("103")
  await assert.rejects(owner.actions.selectTenant("102"), { kind: "invalidResponse" })
  assert.equal(owner.getSnapshot().user, null)
  assert.equal(tokens.getAccessToken(), null)
  assert.deepEqual(env.calls, [...rotation, "csrf", "tenant-context"])
})

test("duplicate selection and automatic renewal cannot overlap the active selection", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  const response = pause()
  env.replies["tenant-context"] = async () => {
    await response.wait()
    return selectedTenant("101")
  }
  const pending = owner.actions.selectTenant("101")
  await response.started
  t.mock.timers.tick(90000)
  env.resume()
  await assert.rejects(owner.actions.selectTenant("102"), { kind: "busy" })
  assert.deepEqual(env.calls, [...rotation, "csrf", "tenant-context"])
  response.release()
  await pending
  assert.equal(owner.getSnapshot().tenantId, "101")
  assert.deepEqual(env.calls, [...rotation, ...selection])
})

test("selection cannot start while an automatic renewal is in flight", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  const response = pause()
  env.replies.refresh = async () => {
    await response.wait()
    return selectedTenant("101")
  }
  t.mock.timers.tick(90000)
  await response.started
  await assert.rejects(owner.actions.selectTenant("102"), { kind: "busy" })
  response.release()
  await owner.whenSettled()
  assert.deepEqual(env.calls, [...rotation, ...rotation])
})

test("logout waits for a dispatched selection and prevents its late response from restoring auth", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  const response = pause()
  env.replies["tenant-context"] = async () => {
    await response.wait()
    return selectedTenant("101")
  }
  const pending = owner.actions.selectTenant("101")
  const cancelled = assert.rejects(pending, { kind: "cancelled" })
  await response.started
  const logout = owner.actions.signOut()
  assert.equal(owner.getSnapshot().status, "loggingOut")
  assert.deepEqual(env.calls, [...rotation, "csrf", "tenant-context"])
  response.release()
  await Promise.all([logout, cancelled])
  assert.equal(owner.getSnapshot().notice, null)
  assert.equal(owner.getSnapshot().logoutNotice, "auth.loggedOut")
  assert.equal(tokens.getAccessToken(), null)
  assert.deepEqual(env.calls, [...rotation, "csrf", "tenant-context", "csrf", "logout"])
})

test("new login clears synchronously and a late query cannot repopulate or erase new data", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  const key = ["private"]
  const late = Promise.withResolvers()
  let aborted = false
  const query = env.client.fetchQuery({
    queryKey: key,
    queryFn({ signal }) {
      signal.addEventListener("abort", () => { aborted = true })
      return late.promise
    },
  })
  const cancelled = assert.rejects(query)
  env.client.setQueryData(["old"], "old")
  const observed = []
  owner.subscribe(() => {
    if (owner.getSnapshot().user) observed.push([aborted, env.client.getQueryCache().getAll().length])
  })
  await owner.actions.signIn(credentials)
  assert.deepEqual(observed, [[true, 0]])
  env.client.setQueryData(key, "new")
  late.resolve("old")
  await cancelled
  await owner.whenSettled()
  assert.equal(env.client.getQueryData(key), "new")
})

test("mismatched renewed identity and Me clear the previous account and its cache", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.client.setQueryData(["private"], "old")
  const other = { ...user, userId: 2 }
  env.replies.refresh = () => Response.json({
    user: other, accessToken: "other.test.value", tokenType: "Bearer", expiresIn: 120,
    scope: "ACCOUNT", tenantId: null,
  })
  env.replies.me = () => Response.json(other)
  t.mock.timers.tick(90000)
  await owner.whenSettled()
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.equal(env.client.getQueryCache().getAll().length, 0)
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.read().state, "blocked")
})

test("focus reconciles a missed epoch change before any overdue renewal", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.change("login")
  t.mock.timers.setTime(now + 180000)
  env.resume()
  await owner.whenSettled()
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.deepEqual(env.calls, rotation)
})

test("epoch change while waiting for the lock prevents stale restoration", async t => {
  const env = setup(t)
  const owner = env.open()
  const waiting = pause()
  env.beforeGrant = waiting.wait
  const init = owner.initialize()
  await waiting.started
  env.change("login")
  waiting.release()
  await init
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.deepEqual(env.calls, [])
})

test("an obsolete timer cannot renew a replacement login", async t => {
  const env = setup(t)
  const timers = t.mock.method(globalThis, "setTimeout")
  const owner = env.open()
  await owner.initialize()
  const old = timers.mock.calls.find(call => call.arguments[1] === 90000).arguments[0]
  env.change("login")
  env.notify()
  await owner.actions.signIn(credentials)
  env.notify()
  t.mock.timers.setTime(now + 91000)
  old()
  await owner.whenSettled()
  assert.deepEqual(env.calls, [...rotation, ...login])
  assert.ok(owner.getSnapshot().user)
})

test("expired refresh token ends renewal and preserves the expiry notice", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.replies.refresh = () => Response.json({ code: "AUTH_REFRESH_TOKEN_INVALID" }, { status: 401 })
  t.mock.timers.tick(90000)
  await owner.whenSettled()
  assert.equal(owner.getSnapshot().expired, true)
  assert.equal(owner.getSnapshot().notice, "auth.expired")
  env.resume()
  assert.deepEqual(env.calls, [...rotation, "csrf", "refresh"])
})

test("all form actions use the lock and the real CSRF transport", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  const pending = { ...user, status: "PENDING", verificationDeliveryStatus: "SENT" }
  env.replies.signup = () => Response.json(pending, { status: 201 })
  env.replies["resend-verification-code"] = () => Response.json(pending)
  env.replies["verify-email"] = () => Response.json({ ...user, emailVerifiedAt: "2026-12-15T12:00:00" })
  const { signup, resendVerificationCode, verifyEmail, signIn } = owner.actions
  await signup({ ...credentials, displayName: user.displayName })
  await resendVerificationCode(credentials)
  await verifyEmail({ ...credentials, code: "012345" })
  const submitting = signIn(credentials)
  assert.equal(owner.getSnapshot().status, "authenticating")
  await assert.rejects(signIn(credentials), { kind: "busy" })
  await submitting
  assert.equal(env.locks.length, 4)
  assert.deepEqual(env.calls, ["csrf", "signup", "csrf", "resend-verification-code", "csrf", "verify-email", ...login])
  assert.equal(owner.getSnapshot().status, "authenticated")
})

test("login confirmation errors remain observable by the submitting form", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  env.replies.me = () => Response.json({ code: "AUTH_ACCESS_TOKEN_INVALID" }, { status: 401 })
  await assert.rejects(owner.actions.signIn(credentials), {
    status: 401, code: "AUTH_ACCESS_TOKEN_INVALID", kind: "confirmation",
  })
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.equal(env.read().state, "blocked")
})

test("an explicit login cancellation before dispatch cannot submit credentials", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  const controller = new AbortController()
  const gate = pause()
  env.replies.csrf = gate.wait
  const result = owner.actions.signIn(credentials, controller.signal)
  await gate.started
  controller.abort()
  gate.release()
  await assert.rejects(result, { kind: "cancelled" })
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.deepEqual(env.calls, ["csrf"])
})

test("production builds without an explicit origin, preview and other modes cannot enable authentication", async t => {
  setPublicOrigin(t, undefined)
  assert.equal(configuredOrigin(development), origin)
  assert.equal(configuredOrigin({ ...development, isPreview: true }), null)
  assert.equal(configuredOrigin({ ...development, command: "build" }), null)
  assert.equal(configuredOrigin({ ...development, mode: "production" }), null)
  const env = setup(t)
  const owner = env.open({ origin: configuredOrigin(production) })
  await owner.initialize()
  await assert.rejects(owner.actions.signIn(credentials))
  assert.equal(owner.getSnapshot().notice, "auth.disabled")
  assert.deepEqual(env.calls, [])
})

test("Docker enables auth only on its canonical browser origin", async t => {
  setDockerNginxPort(t, "28080")
  const dockerOrigin = configuredOrigin(development)
  const env = setup(t, null)
  for (const browserOrigin of ["http://localhost:28080", origin, "http://127.0.0.1:28080", "http://localhost:25173"]) {
    env.browser.location.origin = browserOrigin
    const owner = env.open({ origin: dockerOrigin })
    await owner.initialize()
    if (browserOrigin === "http://localhost:28080") {
      assert.equal(owner.getSnapshot().status, "anonymous")
    } else {
      assert.equal(owner.getSnapshot().notice, "auth.origin")
      await assert.rejects(owner.actions.signIn(credentials))
    }
    await owner.dispose()
  }
  assert.deepEqual(env.calls, [])
})

for (const value of [undefined, origin + "/", origin + "?x", origin + "#x", origin + "/login",
  "http://test@127.0.0.1:5174", "http://127.0.0.1:28080"]) {
  test(`missing, invalid or noncanonical origin: ${value}`, async t => {
    const env = setup(t)
    const owner = env.open({ origin: value })
    await owner.initialize()
    assert.equal(owner.getSnapshot().notice, "auth.origin")
    await assert.rejects(owner.actions.signIn(credentials))
    await assert.rejects(owner.actions.verifyEmail(credentials))
    assert.deepEqual(env.calls, [])
  })
}

for (const capability of ["navigator", "localStorage", "crypto", "isSecureContext"]) {
  test(`missing ${capability} cannot enable an uncoordinated fallback`, async t => {
    const env = setup(t)
    env.browser[capability] = undefined
    const owner = env.open()
    await owner.initialize()
    assert.equal(owner.getSnapshot().notice, "auth.unavailable")
    await assert.rejects(owner.actions.signIn(credentials))
    assert.deepEqual(env.calls, [])
  })
}

test("a second tab restores independently without replacing the first tab's token or cache", async t => {
  const env = setup(t)
  const first = env.open()
  await first.initialize()
  const original = tokens.getAccessToken()
  env.client.setQueryData(["private"], "local")
  const secondTokens = await import("../src/features/auth/lib/accessToken.js?secondTab")
  const second = createAuthOwner(new QueryClient(), { origin, browser: env.browser, tokens: secondTokens })
  t.after(() => second.dispose())
  await second.initialize()
  env.resume()
  assert.ok(secondTokens.getAccessToken() && secondTokens.getAccessToken() !== original)
  assert.ok(tokens.getAccessToken() === original)
  assert.equal(env.client.getQueryData(["private"]), "local")
  assert.deepEqual(env.calls, [...rotation, ...rotation])
})

test("a lock manager that rejects acquisition blocks further authentication", async t => {
  const env = setup(t)
  env.browser.navigator.locks.request = () => Promise.reject(new Error("Denied"))
  const owner = env.open()
  await owner.initialize()
  assert.equal(owner.getSnapshot().notice, "auth.unavailable")
  await assert.rejects(owner.actions.signIn(credentials))
  assert.deepEqual(env.calls, [])
})

test("login preserves the server code and rate-limit delay after synchronous invalidation", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  const code = "AUTH_RATE_LIMIT_EXCEEDED"
  env.replies.login = () => Response.json({ code }, { status: 429, headers: { "Retry-After": "45" } })
  await assert.rejects(owner.actions.signIn(credentials), { kind: "rateLimit", status: 429, code, retryAfterSeconds: 45 })
  assert.equal(owner.getSnapshot().status, "anonymous")
  env.resume()
  assert.deepEqual(env.calls, ["csrf", "login"])
})

test("signOut clears identity, tokens, queries and timers synchronously and shares one outcome", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  const post = pause()
  env.replies.logout = post.wait
  env.client.setQueryData(["private"], "old")
  let nested
  const off = owner.subscribe(() => {
    if (owner.getSnapshot().status === "loggingOut") nested = owner.actions.signOut()
  })
  const ending = owner.actions.signOut()
  off()
  assert.equal(nested, ending)
  assert.equal(owner.actions.signOut(), ending)
  assert.deepEqual(owner.getSnapshot(), { status: "loggingOut", user: null, expired: false })
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.client.getQueryData(["private"]), undefined)
  await post.started
  const waiting = owner.whenSettled()
  let settled = false
  waiting.then(() => { settled = true })
  env.resume()
  t.mock.timers.tick(5000)
  for (const action of ["signIn", "signup", "verifyEmail", "resendVerificationCode"]) {
    await assert.rejects(owner.actions[action](credentials), { kind: "busy" })
  }
  assert.equal(settled, false)
  post.release()
  assert.equal(await ending, undefined)
  await waiting
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.equal(owner.getSnapshot().notice, null)
  await assert.rejects(owner.actions.signOut(), { kind: "authentication" })
  t.mock.timers.tick(300000)
  env.resume()
  const next = env.open()
  await next.initialize(owner.dispose())
  assert.equal(next.getSnapshot().status, "anonymous")
  assert.deepEqual(env.calls, [...rotation, "csrf", "logout"])
})

test("an expired token does not require rotation or confirmation before signOut", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.browser.document.hidden = true
  t.mock.timers.tick(130000)
  assert.equal(tokens.getAccessToken(), null)
  await owner.actions.signOut()
  assert.deepEqual(env.calls, [...rotation, "csrf", "logout"])
})

for (const outcome of ["success", "rejection", "lost", "malformed", "timeout"]) {
  test(`delayed rotation ${outcome} cannot restore a user or replace the logout outcome`, async t => {
    const env = setup(t)
    const owner = env.open()
    await owner.initialize()
    const gate = pause()
    env.replies.refresh = async request => {
      await gate.wait()
      if (outcome === "lost") throw new TypeError("Failed to fetch")
      if (outcome === "malformed") return Response.json({})
      if (outcome === "timeout") return new Promise((resolve, reject) => {
        request.signal.addEventListener("abort", () => reject(request.signal.reason), { once: true })
        t.mock.timers.tick(10000)
      })
      if (outcome === "rejection") return Response.json({ code: "AUTH_REFRESH_TOKEN_INVALID" }, { status: 401 })
    }
    env.replies.logout = () => Response.json({ code: "AUTH_RATE_LIMIT_EXCEEDED" }, {
      status: 429, headers: { "Retry-After": "23" },
    })
    t.mock.timers.tick(90000)
    await gate.started
    const ending = owner.actions.signOut()
    assert.equal(owner.getSnapshot().status, "loggingOut")
    assert.equal(tokens.getAccessToken(), null)
    gate.release()
    const unknown = ["lost", "malformed", "timeout"].includes(outcome)
    if (unknown) {
      await assert.rejects(ending, { kind: "authentication" })
      assert.equal(owner.getSnapshot().notice, "auth.uncertain")
      assert.equal(owner.getSnapshot().status, "unavailable")
      assert.equal(owner.getSnapshot().logoutNotice, undefined)
      assert.equal(env.read().state, "uncertain")
      await assert.rejects(owner.actions.signIn(credentials))
    } else {
      await assert.rejects(ending, { kind: "rateLimit", code: "AUTH_RATE_LIMIT_EXCEEDED", retryAfterSeconds: 23 })
      assert.equal(owner.getSnapshot().detail, "errors.auth.rateLimitExceeded")
      assert.equal(owner.getSnapshot().seconds, 23)
      assert.equal(owner.getSnapshot().notice, null)
      assert.equal(owner.getSnapshot().logoutNotice, "auth.logoutFailed")
    }
    await owner.whenSettled()
    env.resume()
    t.mock.timers.tick(500000)
    assert.equal(owner.getSnapshot().user, null)
    assert.equal(tokens.getAccessToken(), null)
    const tail = unknown ? [] : ["csrf", "logout"]
    assert.deepEqual(env.calls, [...rotation, "csrf", "refresh", ...tail])
  })
}

for (const phase of ["queued", "csrf", "logout", "received", "lost"]) {
  test(`HMR disposal during logout at ${phase} drains the old owner before replacement`, async t => {
    const env = setup(t)
    const old = env.open()
    await old.initialize()
    const gate = pause()
    if (phase === "queued") env.beforeGrant = gate.wait
    else if (phase === "received") {
      const locks = env.browser.navigator.locks
      const request = locks.request.bind(locks)
      locks.request = async (...args) => {
        locks.request = request
        const result = await request(...args)
        assert.equal(env.read().state, "blocked")
        await gate.wait()
        return result
      }
    }
    else if (phase === "lost") env.replies.logout = async () => {
      await gate.wait()
      throw new TypeError("Failed to fetch")
    }
    else env.replies[phase] = gate.wait
    const ending = old.actions.signOut()
    await gate.started
    const next = env.open()
    const init = next.initialize(old.dispose())
    await Promise.resolve()
    assert.equal(next.getSnapshot().status, "initializing")
    assert.equal(env.locks.length, 2)
    gate.release()
    if (phase === "logout" || phase === "received") await ending
    else await assert.rejects(ending, { kind: phase === "lost" ? "network" : "cancelled" })
    await init
    const calls = phase === "queued" ? [] : phase === "csrf" ? ["csrf"] : ["csrf", "logout"]
    assert.deepEqual(env.calls, [...rotation, ...calls])
    assert.equal(env.read().state, phase === "lost" ? "uncertain" : "blocked")
    if (phase === "lost") {
      assert.equal(next.getSnapshot().notice, "auth.uncertain")
      await assert.rejects(next.actions.signIn(credentials))
      return
    }
    await next.actions.signIn(credentials)
    env.client.setQueryData(["private"], "new")
    const replacement = tokens.getAccessToken()
    await old.dispose()
    await assert.rejects(old.actions.signOut(), { kind: "cancelled" })
    assert.ok(replacement && tokens.getAccessToken() === replacement)
    assert.equal(env.client.getQueryData(["private"]), "new")
  })
}

for (const phase of ["queued", "csrf", "login", "me"]) {
  test(`signOut during login at ${phase} only targets an accepted login of this owner`, async t => {
    const env = setup(t, null)
    const owner = env.open()
    await owner.initialize()
    const gate = pause()
    if (phase === "queued") env.beforeGrant = gate.wait
    else env.replies[phase] = gate.wait
    const submitting = assert.rejects(owner.actions.signIn(credentials), { kind: "cancelled" })
    await gate.started
    const ending = owner.actions.signOut()
    assert.equal(owner.getSnapshot().status, "loggingOut")
    gate.release()
    if (phase === "queued" || phase === "csrf") {
      await assert.rejects(ending, { kind: "cancelled" })
      assert.equal(owner.getSnapshot().logoutNotice, "auth.logoutNotSent")
      assert.deepEqual(env.calls, phase === "queued" ? [] : ["csrf"])
    } else {
      await ending
      const prefix = phase === "login" ? ["csrf", "login"] : login
      assert.deepEqual(env.calls, [...prefix, "csrf", "logout"])
      assert.equal(env.read().state, "blocked")
    }
    await submitting
    assert.equal(owner.getSnapshot().status, "anonymous")
    assert.equal(tokens.getAccessToken(), null)
  })
}

test("signOut reentered from the authenticating publication prevents login dispatch", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  let ending
  owner.subscribe(() => {
    if (owner.getSnapshot().status === "authenticating") ending = owner.actions.signOut()
  })
  const submitting = owner.actions.signIn(credentials)
  await Promise.all([assert.rejects(submitting, { kind: "cancelled" }), assert.rejects(ending, { kind: "cancelled" })])
  assert.deepEqual(env.calls, [])
  assert.equal(owner.getSnapshot().status, "anonymous")
})

test("an anonymous owner cannot sign out a replacement observed during lock wait", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  const gate = pause()
  env.beforeGrant = gate.wait
  const ending = owner.actions.signOut()
  await gate.started
  env.change("login")
  const raw = env.raw
  env.notify()
  assert.equal(owner.getSnapshot().status, "loggingOut")
  gate.release()
  await assert.rejects(ending, { kind: "cancelled" })
  await assert.rejects(owner.actions.signOut(), { kind: "authentication" })
  assert.equal(owner.getSnapshot().notice, "auth.changed")
  assert.equal(owner.getSnapshot().logoutNotice, undefined)
  assert.equal(env.raw, raw)
  assert.deepEqual(env.calls, rotation)
})

test("logout service failure remains observable and disables restoration across page events", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.replies.logout = () => Response.json({ code: "AUTH_LOGOUT_OPERATION_FAILED" }, { status: 500 })
  await assert.rejects(owner.actions.signOut(), { kind: "http", code: "AUTH_LOGOUT_OPERATION_FAILED", status: 500 })
  env.resume()
  await assert.rejects(owner.actions.signIn(credentials), { kind: "authentication" })
  assert.equal(owner.getSnapshot().notice, "auth.uncertain")
  assert.deepEqual(env.calls, [...rotation, "csrf", "logout"])
})

test("logout during initial rotation prevents restoration and waits for the dispatched POST", async t => {
  const env = setup(t)
  const owner = env.open()
  const gate = pause()
  env.replies.refresh = gate.wait
  const init = owner.initialize()
  await gate.started
  const ending = owner.actions.signOut()
  assert.equal(owner.getSnapshot().status, "loggingOut")
  assert.deepEqual(env.calls, ["csrf", "refresh"])
  gate.release()
  await Promise.all([init, ending])
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.equal(tokens.getAccessToken(), null)
  assert.deepEqual(env.calls, ["csrf", "refresh", "csrf", "logout"])
})

test("an unknown login result never authorizes a follow-up logout POST", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  const gate = pause()
  env.replies.login = async () => { await gate.wait(); throw new TypeError("Failed to fetch") }
  const loginFailure = assert.rejects(owner.actions.signIn(credentials), { kind: "network" })
  await gate.started
  const ending = assert.rejects(owner.actions.signOut(), { kind: "cancelled" })
  gate.release()
  await Promise.all([loginFailure, ending])
  assert.equal(owner.getSnapshot().notice, "auth.uncertain")
  assert.equal(owner.getSnapshot().status, "unavailable")
  assert.equal(owner.getSnapshot().logoutNotice, undefined)
  await assert.rejects(owner.actions.signIn(credentials), { kind: "authentication" })
  env.resume()
  assert.equal(env.read().state, "uncertain")
  assert.deepEqual(env.calls, ["csrf", "login"])
})

test("a throwing subscriber cannot orphan logout settlement or expose internal errors", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  const off = owner.subscribe(() => { throw new Error("private") })
  await assert.rejects(owner.actions.signOut(), { name: "ApiError", kind: "unknown" })
  off()
  await owner.whenSettled()
  assert.equal(env.read().state, "blocked")
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.deepEqual(env.calls, [...rotation, "csrf", "logout"])
})

test("a throwing subscriber cannot hide local logout from later subscribers", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  const states = []
  owner.subscribe(() => { throw new Error("Subscriber failed") })
  owner.subscribe(() => states.push(owner.getSnapshot().status))
  const ending = assert.rejects(owner.actions.signOut(), { name: "ApiError", kind: "unknown" })
  const immediate = [...states]
  await ending
  await owner.whenSettled()
  assert.deepEqual(immediate, ["loggingOut"])
  assert.deepEqual(states, ["loggingOut", "anonymous"])
  assert.equal(tokens.getAccessToken(), null)
  assert.deepEqual(env.calls, [...rotation, "csrf", "logout"])
})

test("a failed authenticating publication retires login before dispatch and allows a fresh login", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  const off = owner.subscribe(() => {
    if (owner.getSnapshot().status === "authenticating") throw new Error("private subscriber detail")
  })
  const failure = await owner.actions.signIn(credentials).catch(error => error)
  await owner.whenSettled()
  off()
  assert.deepEqual(env.calls, [])
  assert.equal(failure.name, "ApiError")
  assert.equal(failure.kind, "unknown")
  assert.equal(failure.message, "API request failed (unknown)")
  assert.ok(!JSON.stringify(failure).includes("private"))
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.equal(owner.getSnapshot().user, null)
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.raw, null)
  await owner.actions.signIn(credentials)
  assert.deepEqual(env.calls, login)
  assert.equal(owner.getSnapshot().status, "authenticated")
})

test("a second subscriber failure during cleanup preserves the first normalized login failure", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  const states = []
  owner.subscribe(() => {
    const { status } = owner.getSnapshot()
    states.push(status)
    if (status === "authenticating") throw new DOMException("private", "AbortError")
    throw new Error("private cleanup failure")
  })
  await assert.rejects(owner.actions.signIn(credentials), {
    name: "ApiError", kind: "cancelled", message: "API request failed (cancelled)",
  })
  await owner.whenSettled()
  assert.deepEqual(states, ["authenticating", "anonymous"])
  assert.deepEqual(env.calls, [])
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.raw, null)
})

test("a subscriber throwing after synchronous signOut leaves logout in control of settlement", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  const states = []
  let ending
  owner.subscribe(() => {
    const { status } = owner.getSnapshot()
    states.push(status)
    if (status === "authenticating") {
      ending = assert.rejects(owner.actions.signOut(), { name: "ApiError", kind: "cancelled" })
      throw new Error("private subscriber detail")
    }
  })
  const submitting = owner.actions.signIn(credentials)
  assert.equal(owner.getSnapshot().status, "loggingOut")
  await Promise.all([
    assert.rejects(submitting, { name: "ApiError", kind: "unknown", message: "API request failed (unknown)" }),
    ending, owner.whenSettled(),
  ])
  assert.deepEqual(states, ["authenticating", "loggingOut", "anonymous"])
  assert.deepEqual(env.calls, [])
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.raw, null)
})

for (const [status, code, notice] of [
  [204, null, "auth.loggedOut"],
  [403, "SECURITY_ACCESS_DENIED", "auth.logoutFailed"],
  [429, "AUTH_RATE_LIMIT_EXCEEDED", "auth.logoutFailed"],
  [503, "AUTH_RATE_LIMIT_UNAVAILABLE", "auth.logoutFailed"],
  [503, "AUTH_REFRESH_TOKEN_UNAVAILABLE", "auth.logoutUnconfirmed"],
  [500, "AUTH_LOGOUT_OPERATION_FAILED", "auth.logoutUnconfirmed"],
  [200, null, "auth.logoutUnconfirmed"],
]) {
  test(`shared logout handlers observe one ${status} ${code ?? "response"} and publish one outcome`, async t => {
    const env = setup(t)
    const owner = env.open()
    await owner.initialize()
    const post = pause()
    env.replies.logout = async () => {
      await post.wait()
      return code ? Response.json({ code, detail: "private" }, { status, headers: { "Retry-After": "17" } }) :
        new Response(null, { status })
    }
    const notices = []
    owner.subscribe(() => {
      const { logoutNotice } = owner.getSnapshot()
      if (logoutNotice) notices.push(logoutNotice)
    })
    const desktop = requestLogout(owner.actions.signOut)
    const mobile = requestLogout(owner.actions.signOut)
    await post.started
    assert.equal(owner.getSnapshot().status, "loggingOut")
    assert.deepEqual(notices, [])
    post.release()
    await Promise.all([desktop, mobile, owner.whenSettled()])
    env.resume()
    assert.deepEqual(notices, [notice])
    assert.deepEqual(env.calls, [...rotation, "csrf", "logout"])
    const snapshot = owner.getSnapshot()
    assert.equal(snapshot.user, null)
    assert.ok(!JSON.stringify(snapshot).includes("private"))
    if (notice === "auth.logoutUnconfirmed") {
      assert.equal(snapshot.status, "unavailable")
      assert.equal(snapshot.notice, "auth.uncertain")
      assert.equal(env.read().state, "uncertain")
      await assert.rejects(owner.actions.signIn(credentials))
    } else {
      assert.equal(snapshot.status, "anonymous")
      assert.equal(env.read().state, "blocked")
      if (status === 429) assert.equal(snapshot.seconds, 17)
      await owner.actions.signIn(credentials)
      assert.equal(owner.getSnapshot().status, "authenticated")
      assert.equal(owner.getSnapshot().logoutNotice, undefined)
      assert.equal(owner.getSnapshot().seconds, undefined)
    }
  })
}

for (const phase of ["csrf", "logout", "lock", "storage"]) {
  test(`logout failure at ${phase} distinguishes unsent from uncertain operations`, async t => {
    const env = setup(t)
    const owner = env.open()
    await owner.initialize()
    const fail = () => { throw new TypeError("Failed to fetch") }
    if (phase === "lock") env.browser.navigator.locks.request = fail
    else if (phase === "storage") env.browser.localStorage.setItem = fail
    else env.replies[phase] = fail
    await requestLogout(owner.actions.signOut)
    const sent = phase === "logout"
    const snapshot = owner.getSnapshot()
    assert.equal(snapshot.logoutNotice, sent ? "auth.logoutUnconfirmed" : "auth.logoutNotSent")
    assert.equal(snapshot.status, phase === "csrf" ? "anonymous" : "unavailable")
    assert.equal(snapshot.user, null)
    assert.equal(tokens.getAccessToken(), null)
    assert.equal(env.read().state, sent ? "uncertain" : phase === "csrf" ? "blocked" : "ready")
    const calls = sent ? ["csrf", "logout"] : phase === "csrf" ? ["csrf"] : []
    assert.deepEqual(env.calls, [...rotation, ...calls])
  })
}

test("disposal drains a button submission without publishing a late success", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  const post = pause()
  env.replies.logout = post.wait
  const events = []
  owner.subscribe(() => events.push(owner.getSnapshot().status))
  const pending = requestLogout(owner.actions.signOut)
  await post.started
  const next = env.open()
  const init = next.initialize(owner.dispose())
  post.release()
  await Promise.all([pending, init])
  assert.deepEqual(events, ["loggingOut"])
  assert.equal(next.getSnapshot().status, "anonymous")
  assert.equal(next.getSnapshot().logoutNotice, undefined)
  assert.equal(next.getSnapshot().notice, null)
  assert.deepEqual(env.calls, [...rotation, "csrf", "logout"])
})

for (const [delivery, outcome] of [
  ["channel", "success"], ["channel", "rejected"], ["storage", "success"],
  ["storage", "lost"], ["channel", "lost"], ["resume", "success"], ["resume", "lost"],
  ["preflight", "success"],
]) {
  test(`second owner reconciles ${outcome} logout through ${delivery} without inferring success`, async t => {
    const env = setup(t)
    const local = env.open()
    await local.initialize()
    const remoteTokens = await import("../src/features/auth/lib/accessToken.js?remoteLogout")
    const cache = new QueryClient()
    if (delivery === "storage") env.browser.BroadcastChannel = undefined
    const remote = createAuthOwner(cache, { origin, browser: env.browser, tokens: remoteTokens })
    t.after(() => remote.dispose())
    await remote.initialize()
    cache.setQueryData(["private"], "old")
    assert.ok(remoteTokens.getAccessToken())
    const post = pause()
    env.replies.logout = async () => {
      await post.wait()
      if (outcome === "lost") throw new TypeError("Failed to fetch")
      if (outcome === "rejected") return Response.json({ code: "SECURITY_ACCESS_DENIED" }, { status: 403 })
    }
    function notify() {
      if (delivery === "channel") env.notify()
      if (delivery === "storage") {
        env.browser.dispatchEvent(Object.assign(new Event("storage"), { key: "tsunagu-work.auth.control" }))
      }
    }
    const ending = requestLogout(local.actions.signOut)
    await post.started
    assert.equal(env.read().state, "pending")
    notify()
    if (delivery === "channel" || delivery === "storage") {
      assert.equal(remote.getSnapshot().status, "loggingOut")
      assert.equal(remote.getSnapshot().logoutNotice, "auth.sessionEndedElsewhere")
      assert.equal(remote.getSnapshot().user, null)
      assert.equal(remoteTokens.getAccessToken(), null)
      assert.equal(cache.getQueryData(["private"]), undefined)
      await assert.rejects(remote.actions.signIn(credentials), { kind: "busy" })
    } else {
      assert.equal(remote.getSnapshot().status, "authenticated")
    }
    post.release()
    await ending
    notify()
    if (delivery === "resume") {
      t.mock.timers.setTime(now + 180000)
      env.resume()
    }
    if (delivery === "preflight") await assert.rejects(remote.protectedApi.get("/fixtures/items"))
    const state = remote.getSnapshot()
    assert.equal(state.user, null)
    assert.equal(remoteTokens.getAccessToken(), null)
    assert.equal(cache.getQueryData(["private"]), undefined)
    if (outcome === "lost") {
      assert.equal(state.status, "unavailable")
      assert.equal(state.notice, "auth.uncertain")
      assert.equal(state.logoutNotice, "auth.logoutUnconfirmed")
      await assert.rejects(remote.actions.signIn(credentials))
      await assert.rejects(remote.actions.signup(credentials))
    } else {
      assert.equal(env.read().state, "blocked")
      assert.equal(state.status, "anonymous")
      assert.equal(state.logoutNotice, "auth.sessionEndedElsewhere")
      assert.equal(local.getSnapshot().logoutNotice, outcome === "success" ? "auth.loggedOut" : "auth.logoutFailed")
    }
    t.mock.timers.tick(300000)
    env.resume()
    await remote.whenSettled()
    assert.deepEqual(env.calls, [...rotation, ...rotation, "csrf", "logout"])
    assert.equal(remote.getSnapshot().logoutNotice, state.logoutNotice)
  })
}

for (const state of ["ready", "blocked"]) {
  test(`a ${state} replacement login after lock release suppresses obsolete logout success`, async t => {
    const env = setup(t)
    const owner = env.open()
    await owner.initialize()
    const locks = env.browser.navigator.locks
    const request = locks.request.bind(locks)
    locks.request = async (...args) => {
      const result = await request(...args)
      env.change("login")
      env.raw = JSON.stringify({ ...env.read(), state })
      return result
    }
    const notices = []
    owner.subscribe(() => notices.push(owner.getSnapshot().logoutNotice))
    await requestLogout(owner.actions.signOut)
    assert.equal(owner.getSnapshot().notice, "auth.changed")
    assert.ok(!notices.includes("auth.loggedOut"))
    assert.equal(env.read().kind, "login")
    assert.equal(env.read().state, state)
    assert.deepEqual(env.calls, [...rotation, "csrf", "logout"])
  })
}

test("a 204 without durable completion does not publish logout success", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.replies.logout = () => {
    env.browser.localStorage.setItem = () => { throw new Error("Storage denied") }
    return new Response(null, { status: 204 })
  }
  await requestLogout(owner.actions.signOut)
  assert.equal(owner.getSnapshot().logoutNotice, "auth.logoutUnconfirmed")
  assert.equal(owner.getSnapshot().status, "unavailable")
  assert.equal(owner.getSnapshot().notice, "auth.unavailable")
  assert.equal(env.read().state, "pending")
  await assert.rejects(owner.actions.signIn(credentials))
  assert.deepEqual(env.calls, [...rotation, "csrf", "logout"])
})

for (const kind of ["login", "refresh", "logout", "local logout"]) {
  test(`synchronous logout during login does not misidentify a prior blocked ${kind}`, async t => {
    const local = kind === "local logout"
    const env = setup(t, local ? record : { ...record, kind, state: "blocked" })
    const owner = env.open()
    await owner.initialize()
    if (local) {
      await owner.actions.signOut()
      assert.equal(owner.getSnapshot().logoutNotice, "auth.loggedOut")
      env.calls.length = 0
    }
    const before = env.raw
    const notices = []
    let ending
    owner.subscribe(() => {
      const { status, notice, logoutNotice } = owner.getSnapshot()
      if (notice || logoutNotice) notices.push(notice ?? logoutNotice)
      if (status === "authenticating") ending = owner.actions.signOut()
    })
    const submitting = owner.actions.signIn(credentials)
    assert.equal(owner.actions.signOut(), ending)
    await Promise.all([assert.rejects(submitting, { kind: "cancelled" }),
      assert.rejects(ending, { kind: "cancelled" }), owner.whenSettled()])
    assert.deepEqual(env.calls, [])
    assert.equal(env.raw, before)
    assert.equal(tokens.getAccessToken(), null)
    assert.equal(owner.getSnapshot().user, null)
    assert.equal(owner.getSnapshot().status, "anonymous")
    assert.deepEqual(notices, ["auth.logoutNotSent"])
  })
}

test("a new remote logout supersedes a queued local attempt without a second POST", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.client.setQueryData(["private"], "old")
  const gate = pause()
  env.beforeGrant = gate.wait
  const ending = assert.rejects(owner.actions.signOut(), { kind: "cancelled" })
  await gate.started
  const previous = env.read()
  const remote = {
    ...previous, epoch: crypto.randomUUID(), operation: crypto.randomUUID(),
    kind: "logout", state: "blocked", revision: previous.revision + 2,
  }
  env.raw = JSON.stringify(remote)
  gate.release()
  await ending
  assert.deepEqual(env.read(), remote)
  assert.deepEqual(env.calls, rotation)
  assert.equal(owner.getSnapshot().logoutNotice, "auth.sessionEndedElsewhere")
  assert.equal(owner.getSnapshot().user, null)
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.client.getQueryData(["private"]), undefined)
})

function pendingLogout(env) {
  const pending = {
    version: 1, kind: "logout", state: "pending", revision: (env.read()?.revision ?? 0) + 1,
    epoch: crypto.randomUUID(), operation: crypto.randomUUID(),
  }
  env.raw = JSON.stringify(pending)
  return pending
}

for (const event of ["focus", "pageshow", "visibilitychange", "channel", "preflight"]) {
  test(`an open owner detects abandoned logout through ${event} without a session retry`, async t => {
    const guest = event === "channel"
    const env = setup(t, guest ? null : record)
    const owner = env.open()
    await owner.initialize()
    env.client.setQueryData(["private"], "old")
    if (event === "pageshow") {
      env.browser.dispatchEvent(Object.assign(new Event("pagehide"), { persisted: true }))
    }
    const pending = pendingLogout(env)
    if (guest) env.notify()
    else if (event === "preflight") await assert.rejects(owner.protectedApi.get("/fixtures/items"))
    else if (event === "visibilitychange") env.browser.document.dispatchEvent(new Event(event))
    else env.browser.dispatchEvent(Object.assign(new Event(event), { persisted: true }))
    await owner.whenSettled()
    assert.equal(owner.getSnapshot().status, "unavailable")
    assert.deepEqual(env.read(), { ...pending, state: "uncertain", revision: pending.revision + 1 })
    assert.equal(owner.getSnapshot().notice, "auth.uncertain")
    assert.equal(owner.getSnapshot().logoutNotice, "auth.logoutUnconfirmed")
    assert.equal(owner.getSnapshot().user, null)
    assert.equal(tokens.getAccessToken(), null)
    assert.equal(env.client.getQueryData(["private"]), undefined)
    await assert.rejects(owner.actions.signIn(credentials), { kind: "authentication" })
    await assert.rejects(owner.actions.signup(credentials), { kind: "authentication" })
    env.resume()
    await owner.whenSettled()
    assert.equal(env.locks.length, guest ? 1 : 2)
    assert.deepEqual(env.calls, guest ? [] : rotation)
  })
}

test("a queued renewal discovering abandoned logout publishes the final barrier", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  const gate = pause()
  env.beforeGrant = gate.wait
  t.mock.timers.tick(90000)
  await gate.started
  pendingLogout(env)
  gate.release()
  await owner.whenSettled()
  env.resume()
  assert.equal(env.read().state, "uncertain")
  assert.equal(owner.getSnapshot().notice, "auth.uncertain")
  assert.equal(owner.getSnapshot().logoutNotice, "auth.logoutUnconfirmed")
  assert.deepEqual(env.calls, rotation)
})

test("initial logout inspection leaves a replacement pending login untouched", async t => {
  const env = setup(t, { ...record, kind: "logout", state: "pending" })
  const owner = env.open()
  const gate = pause()
  env.beforeGrant = gate.wait
  const init = owner.initialize()
  await gate.started
  env.change("login")
  const replacement = env.raw
  gate.release()
  await init
  await owner.whenSettled()
  assert.equal(env.raw, replacement)
  assert.equal(owner.getSnapshot().user, null)
  assert.deepEqual(env.calls, [])
})

async function delayedLogoutInspection(t) {
  const env = setup(t)
  const owner = env.open()
  const locks = env.browser.navigator.locks
  const request = locks.request.bind(locks)
  const write = work => request("tsunagu-work.auth", {
    mode: "exclusive", signal: new AbortController().signal,
  }, work)
  const delay = pause()
  // Suspend the observer before its request enters the FIFO so no writer overtakes a queued lock.
  locks.request = async (...args) => {
    locks.request = request
    await delay.wait()
    return request(...args)
  }
  function finish(pending, state) {
    env.raw = JSON.stringify({ ...pending, state, revision: pending.revision + 1 })
  }
  function remoteLogin() {
    const pending = {
      ...record, epoch: crypto.randomUUID(), operation: crypto.randomUUID(),
      revision: env.read().revision + 1, state: "pending",
    }
    env.raw = JSON.stringify(pending)
    finish(pending, "ready")
  }
  let settled
  await write(async () => {
    const first = pendingLogout(env)
    settled = owner.initialize()
    await delay.started
    finish(first, "blocked")
  })
  await write(remoteLogin)
  const writes = t.mock.method(env.browser.localStorage, "setItem")
  return { env, owner, write, finish, remoteLogin, settled, writes, resume: delay.release }
}

test("inspection A drains a separate inspection for abandoned logout B without notification", async t => {
  const { env, owner, write, settled, writes, resume } = await delayedLogoutInspection(t)
  const second = await write(() => pendingLogout(env))
  const before = env.locks.length
  const gate = pause()
  let grants = 0
  env.beforeGrant = () => ++grants === 2 ? gate.wait() : undefined
  let initialized = false
  const drained = settled.then(() => { initialized = true })
  resume()
  await Promise.race([gate.started, drained])
  // Keep B queued while all settlement microtasks from A run.
  await setImmediate()
  const early = initialized
  const untouched = env.read()
  gate.release()
  await drained
  assert.deepEqual(untouched, second)
  assert.equal(early, false)
  assert.equal(grants, 2)
  assert.equal(owner.getSnapshot().status, "unavailable")
  assert.equal(owner.getSnapshot().notice, "auth.uncertain")
  assert.equal(owner.getSnapshot().logoutNotice, "auth.logoutUnconfirmed")
  assert.equal(env.locks.length, before + 2)
  assert.equal(writes.mock.callCount(), 1)
  assert.deepEqual(env.read(), { ...second, state: "uncertain", revision: second.revision + 1 })
  await assert.rejects(owner.actions.signIn(credentials), { kind: "authentication" })
  await assert.rejects(owner.protectedApi.get("/fixtures/items"), { kind: "authentication" })
  assert.deepEqual(env.calls, [])
})

test("disposal cancels inspection B discovered under inspection A's lock", async t => {
  const { env, owner, write, settled, writes, resume } = await delayedLogoutInspection(t)
  const second = await write(() => pendingLogout(env))
  const gate = pause()
  let grants = 0
  env.beforeGrant = () => ++grants === 2 ? gate.wait() : undefined
  resume()
  await gate.started
  const disposed = owner.dispose()
  // The fixture checks cancellation at grant, so release the queue before draining.
  gate.release()
  await Promise.all([settled, disposed])
  assert.deepEqual(env.read(), second)
  assert.equal(writes.mock.callCount(), 0)
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.deepEqual(env.calls, [])
})

for (const outcome of ["normal completion", "replacement login"]) {
  test(`repeated observations of live logout B coalesce and preserve ${outcome}`, async t => {
    const { env, owner, write, finish, remoteLogin, settled, writes, resume } = await delayedLogoutInspection(t)
    const gate = pause()
    const locks = env.browser.navigator.locks
    const request = locks.request
    let inspections = 0
    locks.request = async (...args) => {
      inspections++
      await gate.wait()
      return request(...args)
    }
    await write(async () => {
      const second = pendingLogout(env)
      // While B holds the lock, only advisory reconciliation can discover live B.
      resume()
      env.notify()
      env.resume()
      await gate.started
      assert.equal(owner.getSnapshot().status, "loggingOut")
      assert.deepEqual(env.read(), second)
      finish(second, "blocked")
    })
    if (outcome === "replacement login") await write(remoteLogin)
    const expected = env.raw
    gate.release()
    await settled
    assert.equal(inspections, 1)
    assert.equal(writes.mock.callCount(), 0)
    assert.equal(env.raw, expected)
    assert.equal(owner.getSnapshot().status, "anonymous")
    assert.equal(owner.getSnapshot().logoutNotice,
      outcome === "normal completion" ? "auth.sessionEndedElsewhere" : undefined)
    assert.deepEqual(env.calls, [])
  })
}

test("live logout coalesces reentrant inspections and finishes without a final notification", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  const gate = pause()
  const writes = t.mock.method(env.browser.localStorage, "setItem")
  const writer = env.browser.navigator.locks.request("tsunagu-work.auth", {
    mode: "exclusive", signal: new AbortController().signal,
  }, async () => {
    const pending = pendingLogout(env)
    await gate.wait()
    env.raw = JSON.stringify({ ...pending, state: "blocked", revision: pending.revision + 1 })
  })
  await gate.started
  owner.subscribe(owner.checkSession)
  env.notify()
  env.resume()
  await assert.rejects(owner.actions.signIn(credentials), { kind: "busy" })
  assert.equal(env.held, true)
  assert.equal(env.locks.length, 2)
  assert.equal(env.read().state, "pending")
  assert.equal(owner.getSnapshot().status, "loggingOut")
  gate.release()
  await Promise.all([writer, owner.whenSettled()])
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.equal(owner.getSnapshot().logoutNotice, "auth.sessionEndedElsewhere")
  assert.equal(env.read().state, "blocked")
  assert.equal(writes.mock.callCount(), 0)
  assert.deepEqual(env.calls, [])
})

test("two observers finalize an abandoned logout once under the same lock", async t => {
  const env = setup(t, null)
  const first = env.open()
  const second = env.open({ tokens: await import("../src/features/auth/lib/accessToken.js?observer") })
  await Promise.all([first.initialize(), second.initialize()])
  const pending = pendingLogout(env)
  const writes = t.mock.method(env.browser.localStorage, "setItem")
  env.browser.dispatchEvent(Object.assign(new Event("storage"), { key: "tsunagu-work.auth.control" }))
  await Promise.all([first.whenSettled(), second.whenSettled()])
  assert.equal(env.locks.length, 2)
  assert.equal(writes.mock.callCount(), 1)
  assert.deepEqual(env.read(), { ...pending, revision: pending.revision + 1, state: "uncertain" })
  for (const owner of [first, second]) {
    assert.equal(owner.getSnapshot().notice, "auth.uncertain")
    assert.equal(owner.getSnapshot().logoutNotice, "auth.logoutUnconfirmed")
  }
  assert.deepEqual(env.calls, [])
})

for (const source of ["initialization", "notification"]) {
  test(`a throwing subscriber cannot interrupt remote logout inspection during ${source}`, async t => {
    const env = setup(t, null)
    const owner = env.open()
    if (source === "notification") await owner.initialize()
    const pending = pendingLogout(env)
    const states = []
    owner.subscribe(() => {
      if (owner.getSnapshot().status === "loggingOut") throw new Error("Subscriber failed")
    })
    owner.subscribe(() => states.push(owner.getSnapshot().status))
    if (source === "initialization") await owner.initialize()
    else env.notify()
    await owner.whenSettled()
    assert.deepEqual(states, ["loggingOut", "unavailable"])
    assert.equal(owner.getSnapshot().logoutNotice, "auth.logoutUnconfirmed")
    assert.deepEqual(env.read(), { ...pending, state: "uncertain", revision: pending.revision + 1 })
    assert.equal(env.locks.length, 1)
    assert.deepEqual(env.calls, [])
  })
}

test("a throwing subscriber cannot reject background renewal settlement after response loss", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.replies.refresh = () => { throw new TypeError("Failed to fetch") }
  owner.subscribe(() => {
    if (owner.getSnapshot().status === "unavailable") throw new Error("Subscriber failed")
  })
  t.mock.timers.tick(90000)
  await owner.whenSettled()
  assert.equal(owner.getSnapshot().notice, "auth.uncertain")
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.read().state, "uncertain")
  await assert.rejects(owner.actions.signIn(credentials), { kind: "authentication" })
  assert.deepEqual(env.calls, [...rotation, "csrf", "refresh"])
})

test("a failing subscriber cannot orphan an inspection failure", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  pendingLogout(env)
  owner.subscribe(() => {
    if (owner.getSnapshot().status === "unavailable") throw new Error("Subscriber failed")
  })
  env.beforeGrant = () => { throw new Error("Lock denied") }
  env.notify()
  await owner.whenSettled()
  assert.equal(owner.getSnapshot().notice, "auth.unavailable")
  assert.equal(env.read().state, "pending")
  assert.deepEqual(env.calls, [])
})

test("a delayed inspection rejection cannot clear a verified replacement login", async t => {
  const env = setup(t, null)
  const owner = env.open()
  await owner.initialize()
  const gate = pause()
  const locks = env.browser.navigator.locks
  const request = locks.request
  locks.request = async () => {
    locks.request = request
    await gate.wait()
    throw new Error("Lock request rejected")
  }
  const pending = pendingLogout(env)
  env.notify()
  await gate.started
  env.raw = JSON.stringify({ ...pending, state: "blocked", revision: pending.revision + 1 })
  env.notify()
  await owner.actions.signIn(credentials)
  const verified = tokens.getAccessToken()
  const ready = env.raw
  env.client.setQueryData(["private"], "new")
  gate.release()
  await owner.whenSettled()
  assert.equal(owner.getSnapshot().status, "authenticated")
  assert.ok(verified && tokens.getAccessToken() === verified)
  assert.equal(env.client.getQueryData(["private"]), "new")
  assert.equal(env.raw, ready)
  assert.deepEqual(env.calls, login)
})

for (const phase of ["lock", "read", "write", "read-back", "corrupt", "conflict"]) {
  test(`logout inspection fails closed on ${phase} without a retry`, async t => {
    const env = setup(t, null)
    const owner = env.open()
    await owner.initialize()
    const pending = pendingLogout(env)
    const fail = () => { throw new Error("Unavailable") }
    env.beforeGrant = () => {
      if (phase === "lock") fail()
      if (phase === "read") env.browser.localStorage.getItem = fail
      if (phase === "write") env.browser.localStorage.setItem = fail
      if (phase === "read-back") env.browser.localStorage.setItem = () => {}
      if (phase === "corrupt") env.raw = "{"
      if (phase === "conflict") env.raw = JSON.stringify({ ...pending, operation: crypto.randomUUID() })
    }
    env.notify()
    await owner.whenSettled()
    assert.equal(owner.getSnapshot().status, "unavailable")
    assert.equal(owner.getSnapshot().notice, "auth.unavailable")
    assert.equal(owner.getSnapshot().logoutNotice, "auth.logoutUnconfirmed")
    await assert.rejects(owner.actions.signIn(credentials), { kind: "authentication" })
    env.resume()
    await owner.whenSettled()
    assert.equal(env.locks.length, 1)
    if (phase !== "corrupt") assert.equal(env.read().state, "pending")
    assert.deepEqual(env.calls, [])
  })
}

for (const phase of ["queue", "read", "write check"]) {
  test(`HMR disposal at logout inspection ${phase} prevents obsolete writes`, async t => {
    const env = setup(t, null)
    const owner = env.open()
    await owner.initialize()
    const pending = pendingLogout(env)
    const gate = pause()
    env.beforeGrant = gate.wait
    env.notify()
    await gate.started
    let drained
    if (phase === "queue") drained = owner.dispose()
    else {
      let reads = 0
      env.browser.localStorage.getItem = () => {
        if (++reads === (phase === "read" ? 1 : 2)) drained = owner.dispose()
        return env.raw
      }
    }
    gate.release()
    await owner.whenSettled()
    assert.ok(drained)
    await drained
    assert.deepEqual(env.read(), pending)
    assert.deepEqual(env.calls, [])
    const next = env.open()
    await next.initialize(drained)
    assert.equal(next.getSnapshot().notice, "auth.uncertain")
    assert.equal(env.read().revision, pending.revision + 1)
    assert.deepEqual(env.calls, [])
  })
}

// --- Explicit recovery from a recoverable uncertainty ---

const uncertainRefresh = { ...record, kind: "refresh", state: "uncertain", revision: 60 }

test("rehearsal record exposes a recovery that ends in a guest login with a confirmed notice", async t => {
  const env = setup(t, uncertainRefresh)
  const owner = env.open()
  await owner.initialize()
  assert.deepEqual(owner.getSnapshot(), {
    status: "unavailable", user: null, expired: false, notice: "auth.uncertain", recoverable: true,
  })
  await assert.rejects(owner.actions.signIn(credentials))
  assert.equal(owner.actions.canStartGuestAction(), false)
  const gate = pause()
  env.replies.logout = gate.wait
  const first = owner.actions.recoverSession()
  assert.equal(owner.actions.recoverSession(), first)
  assert.equal(owner.getSnapshot().recovering, true)
  await gate.started
  assert.equal(owner.getSnapshot().status, "unavailable")
  gate.release()
  await first
  assert.deepEqual(owner.getSnapshot(), {
    status: "anonymous", user: null, expired: false, logoutNotice: "auth.recovered",
  })
  assert.deepEqual(env.calls, ["csrf", "logout"])
  assert.equal(owner.actions.canStartGuestAction(), true)
  await owner.actions.signIn(credentials)
  assert.equal(owner.getSnapshot().status, "authenticated")
  assert.deepEqual(env.calls, ["csrf", "logout", ...login])
})

test("a failed recovery stays blocked with its reason and is never retried automatically", async t => {
  const env = setup(t, uncertainRefresh)
  const owner = env.open()
  await owner.initialize()
  env.replies.logout = () => Response.json({ code: "AUTH_RATE_LIMIT_EXCEEDED" }, {
    status: 429, headers: { "Retry-After": "42" },
  })
  await assert.rejects(owner.actions.recoverSession(), { status: 429 })
  const snapshot = owner.getSnapshot()
  assert.equal(snapshot.status, "unavailable")
  assert.equal(snapshot.notice, "auth.uncertain")
  assert.equal(snapshot.recoverable, true)
  assert.equal(snapshot.recovering, undefined)
  assert.equal(snapshot.logoutNotice, undefined)
  assert.equal(typeof snapshot.recoveryError, "string")
  assert.equal(snapshot.seconds, 42)
  t.mock.timers.tick(600000)
  env.resume()
  await owner.whenSettled()
  await assert.rejects(owner.actions.signIn(credentials))
  assert.deepEqual(env.calls, ["csrf", "logout"])
  assert.equal(env.read().state, "uncertain")
})

for (const kind of ["login", "logout-blocked"]) {
  test(`${kind} state offers no recovery action`, async t => {
    const initial = kind === "login"
      ? { ...record, state: "uncertain" }
      : { ...record, kind: "logout", state: "blocked" }
    const env = setup(t, initial)
    const owner = env.open()
    await owner.initialize()
    assert.equal(owner.getSnapshot().recoverable, undefined)
    await assert.rejects(owner.actions.recoverSession(), { kind: "authentication" })
    assert.deepEqual(env.calls, [])
  })
}

test("a renewal lost after dispatch becomes recoverable and recovery clears prior caches", async t => {
  const env = setup(t)
  const owner = env.open()
  await owner.initialize()
  env.client.setQueryData(["user", 1, "fixture"], { secret: true })
  env.replies.refresh = () => { throw new TypeError("Failed to fetch") }
  t.mock.timers.tick(90000)
  env.resume()
  await owner.whenSettled()
  assert.equal(owner.getSnapshot().notice, "auth.uncertain")
  assert.equal(owner.getSnapshot().recoverable, true)
  assert.equal(env.client.getQueryCache().getAll().length, 0)
  assert.equal(tokens.getAccessToken(), null)
  await owner.actions.recoverSession()
  assert.equal(owner.getSnapshot().logoutNotice, "auth.recovered")
  assert.deepEqual(env.calls, [...rotation, "csrf", "refresh", "csrf", "logout"])
})

test("another tab learns that recovery ended the session without a success claim of its own", async t => {
  const env = setup(t, uncertainRefresh)
  const owner = env.open()
  const other = env.open()
  await owner.initialize()
  await other.initialize()
  assert.equal(other.getSnapshot().recoverable, true)
  await owner.actions.recoverSession()
  env.notify()
  assert.equal(other.getSnapshot().status, "anonymous")
  assert.equal(other.getSnapshot().logoutNotice, "auth.sessionEndedElsewhere")
  await assert.rejects(other.actions.recoverSession(), { kind: "authentication" })
  assert.deepEqual(env.calls, ["csrf", "logout"])
})
