import assert from "node:assert/strict"
import { getEventListeners } from "node:events"
import { test } from "node:test"
import { setImmediate } from "node:timers/promises"
import { credentials, now, pause, record, tokens, user } from "./authOwnerFixture.js"
import { challenge, enabled, fixture, input, install, openGuest, preparation, result } from "./googleFixture.js"

const googleLock = "tsunagu-work.google.attempt"
const authLock = "tsunagu-work.auth"
const complete = [...preparation, "csrf", "google/login", "me"]
const blocked = { ...record, state: "blocked" }

async function page(t, initial = null) {
  const env = fixture(t, initial)
  const owner = await openGuest(env)
  const google = owner.actions.google
  const target = env.browser.document.createElement("div")
  return Object.assign(env, { owner, google, target })
}

async function ready(env, signal) {
  await env.google.prepare(signal)
  assert.equal(env.google.getSnapshot().status, "ready")
  assert.ok(env.google.renderButton(env.target))
  return env.gis.configs[0].callback
}

function tab(env) {
  const browser = Object.assign(new EventTarget(), {
    ...env.browser, document: new EventTarget(), BroadcastChannel: undefined,
  })
  install(browser)
  return openGuest(env, browser)
}

test("inert preparation, SDK first, exact nonce, official button and one verified application session", async t => {
  const env = await page(t, blocked)
  const { owner, google, browser, gis, target } = env
  delete browser.google
  const states = []
  const off = google.subscribe(() => states.push(google.getSnapshot()))
  off()
  google.subscribe(() => states.push(google.getSnapshot()))
  google.subscribe(() => { throw new Error("observer") })
  assert.equal(google.getSnapshot().status, "idle")
  assert.deepEqual(browser.document.scripts, [])
  assert.equal(google.renderButton(target), false)
  const preparing = google.prepare()
  await assert.rejects(google.prepare(), { kind: "busy" })
  assert.equal(browser.document.scripts.length, 1)
  assert.deepEqual(env.calls, [])
  assert.deepEqual(env.order, [])
  t.mock.timers.tick(5000)
  browser.google = { accounts: { id: gis } }
  browser.document.scripts[0].dispatchEvent(new Event("load"))
  await preparing
  assert.equal(google.getSnapshot().expiresAt, now + 35000)
  assert.deepEqual(env.read(), blocked)
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.held, false)
  assert.equal(env.googleHeld, true)
  const { callback } = gis.configs[0]
  assert.deepEqual(gis.configs, [{
    client_id: enabled.VITE_GOOGLE_CLIENT_ID, callback, nonce: challenge.nonce,
    auto_select: false, button_auto_select: false, ux_mode: "popup",
  }])
  assert.equal(callback(input), undefined)
  assert.ok(google.renderButton(target, "ko"))
  assert.ok(google.renderButton(target))
  assert.deepEqual(gis.buttons, [{
    element: target.children[0], options: { type: "standard", size: "large", theme: "outline", locale: "ko" },
  }])
  env.replies.me = request => assert.equal(request.headers.get("Authorization"), "Bearer " + result.accessToken)
  const pending = callback(input)
  assert.equal(google.getSnapshot().status, "submitting")
  assert.deepEqual(target.children, [])
  assert.equal(callback(input), undefined)
  await Promise.resolve()
  assert.equal(callback(input), undefined)
  await pending
  assert.equal(callback(input), undefined)
  assert.equal(owner.getSnapshot().status, "authenticated")
  assert.equal(env.read().state, "ready")
  assert.equal(tokens.getAccessToken().accessToken, result.accessToken)
  assert.deepEqual(env.calls, complete)
  assert.deepEqual(env.order, [googleLock, authLock, authLock])
  assert.equal(env.held || env.googleHeld, false)
  assert.deepEqual(states.map(s => s.status), [
    "loadingSdk", "acquiringOwnership", "requestingChallenge", "ready", "submitting", "succeeded",
  ])
  for (const secret of [input.credential, challenge.nonce, result.accessToken]) {
    assert.ok(!JSON.stringify([states, env.raw, owner.getSnapshot()]).includes(secret))
  }
  await owner.actions.signOut()
  assert.deepEqual(env.order, [googleLock, authLock, authLock, authLock])
})

test("public callers cannot submit credentials, forge guards, or override GIS options", async t => {
  const { owner, google, target, calls, gis } = await page(t)
  const hook = t.mock.fn()
  const api = await import("../src/features/auth/api/authApi.js")
  assert.equal(api.postGoogleLogin, undefined)
  assert.equal(api.postGoogleChallenge, undefined)
  await assert.rejects(api.googleChallenge({ kind: "challenge", beforePost: hook }), { kind: "authentication" })
  await assert.rejects(api.googleLogin(input, hook), { kind: "authentication" })
  await assert.rejects(api.googleLogin(Object.freeze({}), hook), { kind: "authentication" })
  assert.equal(owner.actions.signInWithGoogle, undefined)
  assert.deepEqual(Object.keys(google).sort(), ["cancel", "getSnapshot", "prepare", "renderButton", "subscribe"])
  await assert.rejects(google.prepare({ ...input, beforePost: hook, method: "google" }), { kind: "validation" })
  assert.deepEqual(calls, [])
  await google.prepare()
  await assert.rejects(api.googleLogin(input, hook), { kind: "authentication" })
  assert.equal(google.renderButton(target, { callback: hook, nonce: "fake" }), false)
  assert.deepEqual(gis.buttons, [])
  assert.equal(hook.mock.callCount(), 0)
  assert.deepEqual(calls, preparation)
})

for (const phase of ["cancel", "dispose", "error", "timeout", "malformed"]) {
  test("SDK " + phase + " cannot issue a late challenge or retry implicitly", async t => {
    const env = await page(t)
    const { browser, google, owner, gis } = env
    delete browser.google
    const pending = google.prepare()
    const [script] = browser.document.scripts
    if (phase === "cancel") google.cancel()
    if (phase === "dispose") await owner.dispose()
    if (phase === "error") script.dispatchEvent(new Event("error"))
    if (phase === "timeout") t.mock.timers.tick(10000)
    if (phase === "malformed") {
      browser.google = { accounts: { id: { initialize() {} } } }
      script.dispatchEvent(new Event("load"))
    }
    const kind = phase === "timeout" ? "sdkTimeout" : ["cancel", "dispose"].includes(phase) ? "cancelled" : "sdk"
    await assert.rejects(pending, { kind })
    assert.equal(google.getSnapshot().reloadRequired, ["timeout", "malformed"].includes(phase))
    browser.google = { accounts: { id: gis } }
    script.dispatchEvent(new Event("load"))
    await setImmediate()
    assert.deepEqual(env.order, [])
    assert.deepEqual(env.calls, [])
    assert.equal(getEventListeners(script, "load").length, 0)
    if (phase === "error") await ready(env)
  })
}

test("shared nonqueued lock excludes the other tab until cancellation and permits a fresh attempt", async t => {
  const env = await page(t)
  const other = await tab(env)
  const second = other.actions.google
  const callback = await ready(env)
  await assert.rejects(second.prepare(), { kind: "busy" })
  assert.deepEqual(env.order, [googleLock, authLock, googleLock])
  env.google.cancel()
  await env.owner.whenSettled()
  assert.deepEqual(env.calls, preparation)
  assert.equal(env.googleHeld, false)
  await second.prepare()
  assert.equal(callback(input), undefined)
  assert.deepEqual(env.calls, [...preparation, ...preparation])
  await other.dispose()
  assert.equal(env.googleHeld, false)
})

for (const mode of ["denied", "missing", "cancel", "timeout"]) {
  test("attempt lock " + mode + " fails closed including delayed grants", async t => {
    const env = await page(t)
    const gate = pause()
    if (mode === "missing") delete env.browser.navigator.locks
    if (mode === "denied") env.beforeGoogleGrant = () => { throw new Error(input.credential) }
    if (mode === "cancel" || mode === "timeout") env.beforeGoogleGrant = gate.wait
    const pending = env.google.prepare()
    if (env.beforeGoogleGrant === gate.wait) {
      await gate.started
      if (mode === "cancel") env.google.cancel()
      else t.mock.timers.tick(30000)
    }
    await assert.rejects(pending, { name: "ApiError" })
    gate.release()
    await setImmediate()
    assert.ok(!JSON.stringify(env.google.getSnapshot()).includes(input.credential))
    assert.deepEqual(env.calls, [])
    assert.equal(env.googleHeld, false)
  })
}

for (const phase of ["auth lock", "csrf", "google/challenge", "response"]) {
  test("cancel challenge at " + phase + " and hold ownership until transport settles", async t => {
    const env = await page(t)
    const gate = pause()
    const other = await tab(env)
    const { google } = env
    if (phase === "auth lock") env.beforeGrant = gate.wait
    else if (phase === "response") {
      env.replies["google/challenge"] = () => {
        google.cancel()
        return Response.json(challenge)
      }
    } else {
      env.replies[phase] = async request => {
        await gate.wait()
        assert.equal(request.signal.aborted, false)
        if (phase !== "csrf") return Response.json(challenge)
      }
    }
    const pending = google.prepare()
    if (phase !== "response") {
      await gate.started
      google.cancel()
      assert.equal(env.googleHeld, true)
      await assert.rejects(other.actions.google.prepare(), { kind: "busy" })
      gate.release()
    }
    await assert.rejects(pending, { kind: "cancelled" })
    assert.deepEqual(env.calls, phase === "auth lock" ? [] : phase === "csrf" ? ["csrf"] : preparation)
    assert.equal(env.raw, null)
    assert.equal(env.googleHeld || env.held, false)
    assert.deepEqual(env.gis.configs, [])
    delete env.replies.csrf
    env.replies["google/challenge"] = () => Response.json(challenge)
    await ready(env)
  })
}

for (const [name, kind, reply] of [
  ["malformed", "invalidResponse", () => Response.json({ ...challenge, nonce: "bad" })],
  ["expired", "invalidResponse", t => {
    t.mock.timers.tick(1000)
    return Response.json({ ...challenge, expiresIn: 1 })
  }],
  ["lost", "network", () => { throw new TypeError("Failed to fetch") }],
  ["timeout", "timeout", (t, request) => new Promise((resolve, reject) => {
    request.signal.addEventListener("abort", () => reject(request.signal.reason), { once: true })
    t.mock.timers.tick(10000)
  })],
  ["rate limited", "rateLimit", () => Response.json({ code: "AUTH_RATE_LIMIT_EXCEEDED" },
    { status: 429, headers: { "Retry-After": "12" } })],
  ["disabled", "http", () => Response.json({ code: "AUTH_GOOGLE_AUTH_DISABLED" }, { status: 503 })],
]) {
  test(name + " challenge never initializes GIS or mutates application session control", async t => {
    const env = await page(t, blocked)
    env.replies["google/challenge"] = request => reply(t, request)
    await assert.rejects(env.google.prepare(), { kind })
    const snapshot = env.google.getSnapshot()
    assert.equal(snapshot.error.kind, kind)
    assert.equal(snapshot.error.retryAfterSeconds, name === "rate limited" ? 12 : null)
    assert.equal(snapshot.reloadRequired, false)
    assert.deepEqual(env.calls, preparation)
    assert.equal(env.googleHeld, false)
    assert.deepEqual(env.read(), blocked)
    assert.deepEqual(env.gis.configs, [])
  })
}

for (const ttl of [1, 300]) {
  test("expires at " + ttl + " seconds including time spent acquiring CSRF", async t => {
    const env = await page(t)
    env.replies.csrf = () => { t.mock.timers.tick(500) }
    env.replies["google/challenge"] = () => Response.json({ ...challenge, expiresIn: ttl })
    const callback = await ready(env)
    assert.equal(env.google.getSnapshot().expiresAt, now + ttl * 1000)
    t.mock.timers.tick(ttl * 1000 - 501)
    assert.equal(env.google.getSnapshot().status, "ready")
    t.mock.timers.tick(1)
    await env.owner.whenSettled()
    assert.equal(env.google.getSnapshot().status, "expired")
    assert.equal(env.google.getSnapshot().reloadRequired, true)
    assert.equal(env.googleHeld, false)
    assert.deepEqual(env.target.children, [])
    assert.equal(callback(input), undefined)
    await assert.rejects(env.google.prepare(), { kind: "reloadRequired" })
    assert.deepEqual(env.calls, preparation)
  })
}

for (const point of ["focus", "pageshow", "rollback", "monotonic", "render", "callback", "auth lock", "csrf", "post"]) {
  test("delayed timer cannot extend a challenge at " + point, async t => {
    const env = await page(t)
    const { google, browser, owner } = env
    const expire = () => t.mock.timers.setTime(now + 30000)
    if (point === "render") {
      await google.prepare()
      expire()
      assert.equal(google.renderButton(env.target), false)
    } else {
      const callback = await ready(env)
      if (["focus", "pageshow", "rollback", "monotonic"].includes(point)) {
        if (point === "monotonic") browser.performance.now = () => now + 30000
        else if (point === "rollback") t.mock.timers.setTime(now - 1)
        else expire()
        browser.dispatchEvent(new Event(point === "pageshow" ? point : "focus"))
      } else {
        if (point === "callback") expire()
        if (point === "auth lock") env.beforeGrant = expire
        if (point === "csrf") env.replies.csrf = expire
        if (point === "post") {
          const storage = browser.localStorage
          env.replies.csrf = () => {
            t.mock.method(storage, "getItem", () => {
              expire()
              return env.raw
            }, { times: 1 })
          }
        }
        await assert.rejects(callback(input), { kind: "expired" })
      }
    }
    await owner.whenSettled()
    assert.equal(google.getSnapshot().status, "expired")
    assert.equal(env.googleHeld, false)
    assert.deepEqual(env.calls, ["csrf", "post"].includes(point) ? [...preparation, "csrf"] : preparation)
    assert.equal(env.read()?.state ?? null, ["csrf", "post"].includes(point) ? "blocked" : null)
  })
}

test("only one connected dedicated host may own the button and cleanup preserves siblings", async t => {
  const env = await page(t)
  const { google, target, browser, gis } = env
  const div = () => browser.document.createElement("div")
  await google.prepare()
  const occupied = div()
  occupied.appendChild(div())
  for (const candidate of [null, {}, occupied, Object.assign(div(), { isConnected: false }),
    Object.assign(div(), { ownerDocument: {} }), Object.assign(div(), { hasAttribute: () => false })]) {
    assert.equal(google.renderButton(candidate), false)
  }
  assert.ok(google.renderButton(target))
  assert.equal(google.renderButton(div()), false)
  const sibling = div()
  target.appendChild(sibling)
  assert.equal(gis.buttons.length, 1)
  google.cancel()
  google.cancel()
  assert.deepEqual(target.children, [sibling])
  await env.owner.whenSettled()
  assert.equal(google.getSnapshot().status, "cancelled")
  assert.equal(gis.configs[0].callback(input), undefined)
})

for (const phase of ["initialize", "renderButton"]) {
  test(phase + " exception retires the document without leaking an SDK error", async t => {
    const env = await page(t)
    const { google, gis } = env
    gis[phase] = () => { throw new Error(input.credential) }
    if (phase === "initialize") await assert.rejects(google.prepare(), { kind: "initialization" })
    else {
      await google.prepare()
      assert.equal(google.renderButton(env.target), false)
      await env.owner.whenSettled()
    }
    assert.deepEqual(env.target.children, [])
    assert.equal(google.getSnapshot().status, "failed")
    assert.equal(google.getSnapshot().reloadRequired, true)
    assert.ok(!JSON.stringify(google.getSnapshot()).includes(input.credential))
    await assert.rejects(google.prepare(), { kind: "reloadRequired" })
    assert.equal(env.googleHeld, false)
  })
}

for (const phase of ["before ready", "dispose", "BFCache", "HMR", "abort"]) {
  test(phase + " cannot reuse an initialized callback or reset document ownership", async t => {
    const env = await page(t)
    const { owner, gis, browser } = env
    const controller = new AbortController()
    if (phase === "before ready") {
      gis.initialize = config => {
        gis.configs.push(config)
        assert.equal(config.callback(input), undefined)
      }
    }
    const callback = await ready(env, controller.signal)
    if (phase === "abort") controller.abort()
    else if (phase === "BFCache") {
      browser.dispatchEvent(Object.assign(new Event("pagehide"), { persisted: true }))
      env.resume()
    } else if (phase === "HMR") {
      const next = env.open({ env: enabled })
      await next.initialize(owner.dispose())
      assert.equal(next.actions.google.getSnapshot().reloadRequired, true)
      await assert.rejects(next.actions.google.prepare(), { kind: "reloadRequired" })
    } else await owner.dispose()
    await owner.whenSettled()
    assert.equal(getEventListeners(controller.signal, "abort").length, 0)
    assert.equal(callback(input), undefined)
    assert.equal(env.googleHeld, false)
    assert.deepEqual(env.calls, preparation)
    assert.deepEqual(env.target.children, [])
    assert.equal(gis.configs.length, 1)
  })
}

for (const [name, response] of [
  ["empty", { credential: "" }], ["null", null], ["missing", {}], ["number", { credential: 1 }],
  ["wire format", { credential: "a.b.!" }], ["oversized", { credential: "x".repeat(8189) + ".b.c" }],
  ["accessor", { get credential() { throw new Error("not data") } }],
  ["inherited", Object.create(input)],
]) {
  test("invalid callback " + name + " consumes once before any login epoch or CSRF", async t => {
    const env = await page(t)
    const callback = await ready(env)
    await assert.rejects(callback(response), { kind: "validation" })
    assert.equal(callback(input), undefined)
    assert.equal(env.googleHeld, false)
    assert.deepEqual(env.calls, preparation)
    assert.equal(env.raw, null)
  })
}

for (const action of ["signIn", "signup", "verifyEmail", "resendVerificationCode"]) {
  test(action + " retires account selection without waiting for a Google callback", async t => {
    const env = await page(t)
    const callback = await ready(env)
    const pending = { ...user, status: "PENDING", verificationDeliveryStatus: "SENT" }
    env.replies.signup = () => Response.json(pending, { status: 201 })
    env.replies["verify-email"] = () => Response.json({ ...user, emailVerifiedAt: "2026-01-01T12:00:00" })
    env.replies["resend-verification-code"] = () => Response.json(pending)
    const local = env.owner.actions[action]({ ...credentials, displayName: "Test", code: "123456" })
    assert.equal(callback(input), undefined)
    await local
    await env.owner.whenSettled()
    assert.equal(env.google.getSnapshot().status, "cancelled")
    assert.equal(env.googleHeld, false)
    assert.deepEqual(env.target.children, [])
    assert.deepEqual(env.order, [googleLock, authLock, authLock])
    assert.ok(!env.calls.includes("google/login"))
  })
}

for (const event of ["storage", "broadcast", "no notification", "same epoch under lock", "remote logout"]) {
  test("session replacement via " + event + " never rebases Google login", async t => {
    const env = await page(t)
    env.raw = JSON.stringify(record)
    env.owner.checkSession()
    const callback = await ready(env)
    const next = {
      ...record, revision: 4, operation: crypto.randomUUID(), epoch: crypto.randomUUID(),
    }
    if (event === "same epoch under lock") {
      next.epoch = record.epoch
      next.kind = "refresh"
      env.beforeGrant = () => { env.raw = JSON.stringify(next) }
    } else {
      if (event === "remote logout") Object.assign(next, { kind: "logout", state: "blocked" })
      env.raw = JSON.stringify(next)
    }
    if (event === "storage") env.browser.dispatchEvent(Object.assign(new Event("storage"), { key: null }))
    if (event === "broadcast" || event === "remote logout") env.notify()
    if (event === "no notification" || event === "same epoch under lock") {
      await assert.rejects(callback(input), { kind: "cancelled" })
    } else assert.equal(callback(input), undefined)
    await env.owner.whenSettled()
    assert.deepEqual(env.read(), next)
    assert.equal(env.googleHeld, false)
    assert.deepEqual(env.target.children, [])
    assert.deepEqual(env.calls, preparation)
  })
}

for (const phase of ["before queue", "google/login", "me", "valid past expiry"]) {
  test("submission at " + phase + " drains before unlock and honors retirement", async t => {
    const env = await page(t)
    const { owner, google } = env
    const callback = await ready(env)
    const gate = pause()
    const success = phase === "valid past expiry"
    if (phase === "before queue") {
      google.subscribe(() => {
        if (google.getSnapshot().status === "submitting") google.cancel()
      })
    } else {
      env.replies[success ? "google/login" : phase] = async () => {
        await gate.wait()
        return Response.json(phase === "me" ? user : result)
      }
    }
    const pending = callback(input)
    if (phase !== "before queue") {
      await gate.started
      if (success) t.mock.timers.tick(31000)
      else google.cancel()
      assert.equal(env.googleHeld && env.held, true)
      assert.equal(callback(input), undefined)
      gate.release()
    }
    if (success) await pending
    else await assert.rejects(pending, { kind: "cancelled" })
    assert.equal(env.googleHeld || env.held, false)
    assert.equal(owner.getSnapshot().status, success ? "authenticated" : "anonymous")
    assert.equal(env.read()?.state ?? null, success ? "ready" : phase === "before queue" ? null : "blocked")
    assert.deepEqual(env.calls, phase === "before queue" ? preparation :
      phase === "google/login" ? complete.slice(0, -1) : complete)
  })
}

test("ignored callback rejection publishes only safe retry metadata and never replays", async t => {
  const env = await page(t)
  const callback = await ready(env)
  env.replies["google/login"] = () => Response.json({
    code: "AUTH_RATE_LIMIT_EXCEEDED", detail: input.credential,
  }, { status: 429, headers: { "Retry-After": "23" } })
  callback(input)
  await env.owner.whenSettled()
  const snapshot = env.google.getSnapshot()
  assert.equal(snapshot.error.status, 429)
  assert.equal(snapshot.error.code, "AUTH_RATE_LIMIT_EXCEEDED")
  assert.equal(snapshot.error.retryAfterSeconds, 23)
  assert.equal(snapshot.reloadRequired, true)
  assert.ok(!JSON.stringify(snapshot).includes(input.credential))
  t.mock.timers.tick(60000)
  assert.equal(callback(input), undefined)
  assert.deepEqual(env.calls, complete.slice(0, -1))
})

test("rotation within the captured epoch retires the button on a broadcast alone", async t => {
  const env = await page(t)
  env.raw = JSON.stringify(record)
  env.owner.checkSession()
  const callback = await ready(env)
  env.change("refresh")
  env.notify()
  assert.deepEqual(env.target.children, [])
  assert.equal(callback(input), undefined)
  await env.owner.whenSettled()
  assert.equal(env.googleHeld, false)
  assert.deepEqual(env.calls, preparation)
})

test("missed pending login during SDK loading prevents even Challenge CSRF", async t => {
  const env = await page(t)
  delete env.browser.google
  const preparing = env.google.prepare()
  env.raw = JSON.stringify({ ...record, state: "pending" })
  env.browser.google = { accounts: { id: env.gis } }
  env.browser.document.scripts[0].dispatchEvent(new Event("load"))
  await assert.rejects(preparing, { kind: "cancelled" })
  assert.deepEqual(env.order, [])
  assert.deepEqual(env.calls, [])
})

test("synchronous guest unmount on verified publication cannot cancel an already committed login", async t => {
  const env = await page(t)
  const controller = new AbortController()
  const callback = await ready(env, controller.signal)
  env.owner.subscribe(() => {
    if (env.owner.getSnapshot().status === "authenticated") controller.abort()
  })
  await callback(input)
  assert.equal(env.google.getSnapshot().status, "succeeded")
  assert.equal(env.read().state, "ready")
  assert.deepEqual(env.calls, complete)
})

test("HMR drains dispatched challenge before successor preparation and drops stale cleanup", async t => {
  const env = await page(t)
  const gate = pause()
  const old = new AbortController()
  env.replies["google/challenge"] = async () => {
    await gate.wait()
    return Response.json(challenge)
  }
  const preparing = env.google.prepare(old.signal)
  await gate.started
  const next = env.open({ env: enabled })
  const initializing = next.initialize(env.owner.dispose())
  assert.equal(next.actions.google, null)
  assert.ok(env.googleHeld)
  gate.release()
  await assert.rejects(preparing, { kind: "cancelled" })
  await initializing
  assert.deepEqual(env.gis.configs, [])
  await next.actions.google.prepare()
  old.abort()
  env.google.cancel()
  assert.equal(next.actions.google.getSnapshot().status, "ready")
  assert.equal(env.gis.configs.length, 1)
})

test("synchronous invalidation while initializing cannot publish ready", async t => {
  const env = await page(t)
  env.gis.initialize = config => {
    env.gis.configs.push(config)
    env.google.cancel()
  }
  await assert.rejects(env.google.prepare(), { kind: "cancelled" })
  assert.equal(env.google.getSnapshot().reloadRequired, true)
  assert.equal(env.gis.configs[0].callback(input), undefined)
  assert.equal(env.googleHeld, false)
  assert.deepEqual(env.calls, preparation)
})
