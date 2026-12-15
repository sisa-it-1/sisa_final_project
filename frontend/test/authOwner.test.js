import assert from "node:assert/strict"
import { getEventListeners } from "node:events"
import { after, test } from "node:test"
import { QueryClient } from "@tanstack/react-query"
import config from "../vite.config.js"

const origin = "http://127.0.0.1:5174"
const NativeRequest = globalThis.Request
globalThis.Request = class extends NativeRequest {
  constructor(url, options) {
    super(typeof url === "string" ? new URL(url, origin) : url, options)
  }
}
after(() => { globalThis.Request = NativeRequest })
const { createAuthOwner } = await import("../src/features/auth/lib/authOwner.js")
const tokens = await import("../src/features/auth/lib/accessToken.js")

const now = 1800000000000
const user = { userId: 1, email: "test@example.test", displayName: "Test", status: "ACTIVE" }
const credentials = { email: user.email, password: "fixture-only" }
const record = {
  version: 1, epoch: crypto.randomUUID(), operation: crypto.randomUUID(),
  state: "ready", kind: "login", revision: 2,
}
const csrf = { headerName: "X-XSRF-TOKEN", parameterName: "_csrf", token: "test" }
const rotation = ["csrf", "refresh", "me"]
const login = ["csrf", "login", "me"]

function pause() {
  const started = Promise.withResolvers()
  const end = Promise.withResolvers()
  return {
    started: started.promise,
    release: end.resolve,
    wait() {
      started.resolve()
      return end.promise
    },
  }
}

function setup(t, initial = record) {
  t.mock.timers.enable({ apis: ["Date", "setTimeout"], now })
  const client = new QueryClient()
  const calls = []
  const locks = []
  let held = false
  let channel
  const env = {
    calls, locks, client, replies: {}, expiresIn: 120,
    raw: initial && JSON.stringify(initial),
    read: () => JSON.parse(env.raw),
    notify: () => channel?.onmessage({ data: "changed" }),
    change(kind) {
      const previous = env.read()
      env.raw = JSON.stringify({
        ...previous, kind, revision: previous.revision + 2, operation: crypto.randomUUID(),
        epoch: kind === "login" ? crypto.randomUUID() : previous.epoch,
      })
    },
  }
  const browser = Object.assign(new EventTarget(), {
    document: Object.assign(new EventTarget(), { hidden: false }),
    location: { origin }, isSecureContext: true, crypto,
    localStorage: {
      getItem() { return env.raw },
      setItem(key, value) {
        assert.equal(key, "tsunagu-work.auth.control")
        assert.ok(held)
        env.raw = value
      },
    },
    navigator: { locks: {
      async request(name, { mode, signal }, work) {
        assert.equal(name, "tsunagu-work.auth")
        assert.equal(mode, "exclusive")
        locks.push(name)
        await env.beforeGrant?.()
        signal.throwIfAborted()
        assert.equal(held, false)
        held = true
        try {
          return await work()
        } finally {
          held = false
        }
      },
    } },
    BroadcastChannel: class {
      constructor() { channel = this }
      postMessage(data) { assert.equal(data, "changed") }
      close() { channel = null }
    },
  })
  env.browser = browser
  env.open = (options = {}) => {
    const owner = createAuthOwner(client, { origin, browser, ...options })
    t.after(() => owner.dispose())
    return owner
  }
  env.resume = () => {
    browser.dispatchEvent(new Event("focus"))
    browser.dispatchEvent(new Event("pageshow"))
    browser.document.dispatchEvent(new Event("visibilitychange"))
  }
  t.mock.method(globalThis, "fetch", async request => {
    const path = request.url.slice((origin + "/api/auth/").length)
    calls.push(path)
    assert.ok(held)
    assert.ok(request.url === origin + "/api/auth/" + path)
    assert.equal(request.headers.has("Authorization"), path === "me")
    if (request.method === "POST") assert.ok(request.headers.get(csrf.headerName) === csrf.token)
    const reply = await env.replies[path]?.()
    if (reply) return reply
    if (path === "csrf") return Response.json(csrf)
    if (path === "refresh" || path === "login") {
      return Response.json({ accessToken: "test.access.value", tokenType: "Bearer", expiresIn: env.expiresIn, user })
    }
    if (path === "me") return Response.json({ ...user, displayName: "Verified" })
    throw new Error("Unexpected request")
  })
  return env
}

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
  assert.deepEqual(Object.keys(owner.getSnapshot()).sort(), ["expired", "expiresAt", "status", "user"])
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
  assert.equal(env.client.getQueryData(["private"]), "first")
  assert.equal(owner.getSnapshot().status, "authenticated")
  env.change("login")
  env.notify()
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.client.getQueryData(["private"]), undefined)
  t.mock.timers.tick(180000)
  env.resume()
  assert.deepEqual(env.calls, [...rotation, ...rotation])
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

test("production builds, preview and other modes cannot enable authentication", async t => {
  const configured = options => JSON.parse(config(options).define["import.meta.env.AUTH_ORIGIN"])
  const dev = { command: "serve", mode: "development" }
  assert.equal(configured(dev), origin)
  assert.equal(configured({ ...dev, isPreview: true }), null)
  assert.equal(configured({ ...dev, command: "build" }), null)
  assert.equal(configured({ ...dev, mode: "production" }), null)
  const env = setup(t)
  const owner = env.open({ origin: configured({ command: "build", mode: "production" }) })
  await owner.initialize()
  await assert.rejects(owner.actions.signIn(credentials))
  assert.equal(owner.getSnapshot().notice, "auth.disabled")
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
