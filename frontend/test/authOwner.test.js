import assert from "node:assert/strict"
import { getEventListeners } from "node:events"
import { test } from "node:test"
import { QueryClient } from "@tanstack/react-query"
import config from "../vite.config.js"
import { requestLogout } from "../src/features/auth/lib/logoutPresentation.js"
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

for (const outcome of ["success", "rejection", "lost"]) {
  test(`delayed rotation ${outcome} cannot restore a user or replace the logout outcome`, async t => {
    const env = setup(t)
    const owner = env.open()
    await owner.initialize()
    const gate = pause()
    env.replies.refresh = async () => {
      await gate.wait()
      if (outcome === "lost") throw new TypeError("Failed to fetch")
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
    if (outcome === "lost") {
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
    const tail = outcome === "lost" ? [] : ["csrf", "logout"]
    assert.deepEqual(env.calls, [...rotation, "csrf", "refresh", ...tail])
  })
}

for (const phase of ["queued", "csrf", "logout", "lost"]) {
  test(`HMR disposal during logout at ${phase} drains the old owner before replacement`, async t => {
    const env = setup(t)
    const old = env.open()
    await old.initialize()
    const gate = pause()
    if (phase === "queued") env.beforeGrant = gate.wait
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
    if (phase === "logout") await ending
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
