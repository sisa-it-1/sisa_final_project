import assert from "node:assert/strict"
import { test } from "node:test"
import { QueryClient } from "@tanstack/react-query"
import { configuredOrigin, development, production, publicOrigin, setPublicOrigin } from "./authOriginFixture.js"
import {
  createAuthOwner, credentials, login, now, origin, pause, record, rotation, tokens, user,
} from "./authOwnerFixture.js"
import { enabled, fixture, input, install, openGuest, preparation, result } from "./googleFixture.js"

const { createCoordinatedAuth } = await import("../src/features/auth/lib/refreshCoordinator.js")
const { default: api } = await import("../src/api/client.js")
const path = "google/login"
const post = ["csrf", path]
const confirmed = [...post, "me"]
const blocked = { ...record, state: "blocked" }
const selection = ["csrf", "tenant-context", "me"]

function tenantResult(tenantId) {
  return { ...result, accessToken: `tenant.${tenantId}.access`, scope: "TENANT", tenantId }
}

// Verify and separate preparation traffic so every original login-only
// request order and lock-count assertion still covers exactly that flight.
async function prepare(env, google, browser = env.browser, signal) {
  const start = env.calls.length
  const locks = env.locks.length
  await google.prepare(signal)
  assert.deepEqual(env.calls.splice(start), preparation)
  assert.deepEqual(env.locks.splice(locks), ["tsunagu-work.auth"])
  assert.ok(google.renderButton(browser.document.createElement("div")))
  return browser.google.accounts.id.configs.at(-1).callback
}

async function guest(env, signal) {
  const owner = await openGuest(env)
  env.callback = await prepare(env, owner.actions.google, env.browser, signal)
  return owner
}

function rejects(promise, kind) {
  return assert.rejects(promise, { name: "ApiError", kind })
}

function watchWrites(t, env, inspect) {
  const storage = env.browser.localStorage
  const write = storage.setItem
  t.mock.method(storage, "setItem", (key, value) => {
    write(key, value)
    inspect(env.read())
  })
}

test("Google login confirms only the application candidate under the shared lock before publication", async t => {
  const env = fixture(t, blocked)
  const owner = await guest(env)
  const snapshots = []
  owner.subscribe(() => snapshots.push(owner.getSnapshot()))
  const writes = []
  watchWrites(t, env, value => {
    assert.equal(tokens.getAccessToken(), null)
    assert.equal(owner.getSnapshot().status, "authenticating")
    writes.push(value)
  })
  env.client.setQueryData(["old"], "private")
  const me = pause()
  env.replies.csrf = request => { assert.equal(request.method, "GET") }
  env.replies[path] = async request => {
    assert.equal(request.method, "POST")
    assert.deepEqual(await request.json(), input)
    return Response.json({ ...result, user: { ...user, email: " TEST@example.test " } })
  }
  env.replies.me = async request => {
    assert.equal(request.method, "GET")
    assert.equal(request.headers.get("Authorization"), "Bearer " + result.accessToken)
    await me.wait()
  }
  const submitted = { ...input, email: "unrelated@example.test", method: "local" }
  const pending = env.callback(submitted)
  submitted.credential = "changed.after.start"
  assert.equal(owner.getSnapshot().status, "authenticating")
  await me.started
  assert.ok(env.held)
  assert.equal(env.locks.length, 1)
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.read().state, "pending")
  assert.equal(snapshots.length, 1)
  me.release()
  assert.equal(await pending, undefined)
  const { epoch, operation } = env.read()
  assert.notEqual(epoch, blocked.epoch)
  assert.notEqual(operation, blocked.operation)
  assert.deepEqual(writes, [
    { version: 1, epoch, operation, revision: 3, kind: "login", state: "pending" },
    { version: 1, epoch, operation, revision: 4, kind: "login", state: "ready" },
  ])
  assert.deepEqual(snapshots, [
    { status: "authenticating", expired: false, user: null },
    {
      status: "authenticated", expired: false, user: { ...user, displayName: "Verified" },
      expiresAt: now + 120000, scope: "ACCOUNT", tenantId: null,
    },
  ])
  assert.equal(tokens.getAccessToken().accessToken, result.accessToken)
  assert.equal(env.client.getQueryCache().getAll().length, 0)
  assert.deepEqual(env.calls, confirmed)
})

test("the coordinated method is explicit, rejects unknown values and advances one generation", async t => {
  const env = fixture(t)
  const auth = createCoordinatedAuth({ onChange() {}, getUser: () => null }, { origin, browser: env.browser, env: enabled })
  t.after(auth.dispose)
  const before = auth.generation
  await rejects(auth.login(credentials, undefined, "other"), "validation")
  assert.equal(env.raw, null)
  await rejects(auth.login(input, undefined, "google"), "validation")
  await rejects(auth.login(input, undefined, { method: "google", beforePost() {} }), "validation")
  const callback = await prepare(env, auth.google.actions)
  await callback(input)
  assert.equal(auth.generation, before + 1)
  await rejects(auth.request(undefined, before), "cancelled")
  assert.deepEqual(env.calls, confirmed)
})

for (const [name, overrides] of [
  ["disabled", { VITE_GOOGLE_AUTH_ENABLED: "false" }],
  ["missing client ID", { VITE_GOOGLE_CLIENT_ID: undefined }],
  ["invalid client ID", { VITE_GOOGLE_CLIENT_ID: "invalid" }],
  ["missing trusted origin", { AUTH_ORIGIN: undefined }],
  ["wrong origin", { AUTH_ORIGIN: "http://localhost:5174" }],
]) {
  test(name + " rejects Google silently and keeps local login available", async t => {
    const env = fixture(t)
    const owner = env.open({ env: { ...enabled, ...overrides } })
    await owner.initialize()
    const listener = t.mock.fn()
    owner.subscribe(listener)
    await rejects(owner.actions.google.prepare(), "authentication")
    assert.equal(owner.actions.google.getSnapshot().enabled, false)
    assert.deepEqual(env.gis.configs, [])
    assert.equal(listener.mock.callCount(), 0)
    assert.equal(env.raw, null)
    assert.deepEqual(env.calls, [])
    assert.deepEqual(env.locks, [])
    await owner.actions.signIn({ ...credentials, ...input, method: "google" })
    assert.deepEqual(env.calls, login)
  })
}

for (const [name, options] of [
  ["production without an explicit origin", production],
  ["Preview", { ...development, isPreview: true }],
  ["missing locks"], ["wrong browser origin"],
]) {
  test(name + " leaves Google unavailable even with an enabled flag", async t => {
    const env = fixture(t)
    if (name === "missing locks") delete env.browser.navigator.locks
    if (name === "wrong browser origin") env.browser.location.origin = "http://localhost:5174"
    if (options) setPublicOrigin(t, options.isPreview ? publicOrigin : undefined)
    const trusted = options ? configuredOrigin(options) : origin
    const owner = env.open({ env: { ...enabled, AUTH_ORIGIN: trusted }, origin: trusted })
    await owner.initialize()
    assert.equal(owner.getSnapshot().status, "unavailable")
    assert.equal(owner.actions.google, null)
    assert.equal(env.raw, null)
    assert.deepEqual(env.calls, [])
  })
}

for (const method of ["Local", "Google"]) {
  test(`${method} login uses the configured HTTPS production origin`, async t => {
    setPublicOrigin(t, publicOrigin)
    const trusted = configuredOrigin(production)
    assert.equal(trusted, publicOrigin)
    const env = fixture(t, blocked)
    env.browser.location.origin = publicOrigin
    const owner = env.open({ origin: trusted, env: { ...enabled, AUTH_ORIGIN: trusted } })
    await owner.initialize()
    assert.equal(owner.actions.google.getSnapshot().enabled, true)

    if (method === "Google") {
      const callback = await prepare(env, owner.actions.google)
      await callback(input)
    } else {
      await owner.actions.signIn(credentials)
    }
    assert.equal(owner.getSnapshot().status, "authenticated")
    assert.deepEqual(env.calls, method === "Google" ? confirmed : login)
  })
}

for (const [name, browserOrigin, capabilities, notice] of [
  ["a different scheme", "http://app.example.test", {}, "auth.origin"],
  ["a different host", "https://other.example.test", {}, "auth.origin"],
  ["a different port", `${publicOrigin}:8443`, {}, "auth.origin"],
  ["an insecure context", publicOrigin, { isSecureContext: false }, "auth.unavailable"],
  ["missing Web Locks", publicOrigin, { navigator: {} }, "auth.unavailable"],
  ["missing storage", publicOrigin, { localStorage: undefined }, "auth.unavailable"],
]) {
  test(`production rejects ${name} for both login methods without API requests`, async t => {
    setPublicOrigin(t, publicOrigin)
    const trusted = configuredOrigin(production)
    const env = fixture(t, record)
    env.browser.location.origin = browserOrigin
    Object.assign(env.browser, capabilities)
    const owner = env.open({ origin: trusted, env: { ...enabled, AUTH_ORIGIN: trusted } })
    await owner.initialize()
    assert.equal(owner.getSnapshot().notice, notice)
    await rejects(owner.actions.signIn(credentials), "authentication")
    assert.equal(owner.actions.google, null)
    assert.deepEqual(env.gis.configs, [])
    assert.deepEqual(env.calls, [])
    assert.deepEqual(env.locks, [])
  })
}

test("initializing, pre-aborted and disposed owners cannot start Google login", async t => {
  const env = fixture(t)
  const owner = env.open({ env: enabled })
  const start = pause()
  const init = owner.initialize(start.wait())
  assert.equal(owner.actions.google, null)
  start.release()
  await init
  await rejects(owner.actions.google.prepare(AbortSignal.abort()), "cancelled")
  await owner.dispose()
  await rejects(owner.actions.google.prepare(), "cancelled")
  assert.equal(env.raw, null)
  assert.deepEqual(env.calls, [])
  assert.deepEqual(env.locks, [])
})

test("invalid Google input never starts CSRF or falls back to local credentials", async t => {
  const env = fixture(t, blocked)
  await guest(env)
  await rejects(env.callback(credentials), "validation")
  assert.deepEqual(env.calls, [])
  assert.deepEqual(env.read(), blocked)
  assert.equal(env.read().state, "blocked")
})

test("CSRF response loss before Google dispatch leaves explicit local login available", async t => {
  const env = fixture(t)
  const owner = await guest(env)
  env.replies.csrf = () => { throw new TypeError("Failed to fetch") }
  await rejects(env.callback(input), "network")
  assert.equal(env.read().state, "blocked")
  assert.deepEqual(env.calls, ["csrf"])
  delete env.replies.csrf
  await owner.actions.signIn(credentials)
  assert.deepEqual(env.calls, ["csrf", ...login])
})

for (const [name, changes] of [
  ["missing scope", { scope: undefined }],
  ["missing tenantId", { tenantId: undefined }],
  ["TENANT scope", { scope: "TENANT", tenantId: "101" }],
  ["a tenantId on ACCOUNT scope", { tenantId: "101" }],
  ["missing user", { user: null }],
  ["empty email", { user: { ...user, email: "" } }],
  ["inactive user", { user: { ...user, status: "PENDING" } }],
  ["missing displayName", { user: { ...user, displayName: undefined } }],
  ["invalid candidate", { accessToken: "invalid" }],
  ["credential returned as access token", { accessToken: input.credential }],
  ["candidate expired on arrival", { expiresIn: 1 }],
]) {
  test(name + " cannot acknowledge a Google POST", async t => {
    const env = fixture(t)
    const owner = await guest(env)
    env.replies[path] = () => {
      if (changes.expiresIn) t.mock.timers.tick(1000)
      return Response.json({ ...result, ...changes })
    }
    await rejects(env.callback(input), "invalidResponse")
    assert.equal(env.read().state, "uncertain")
    assert.equal(owner.getSnapshot().status, "unavailable")
    assert.equal(tokens.getAccessToken(), null)
    assert.deepEqual(env.calls, post)
  })
}

for (const [name, reply, kind] of [
  ["different ID", () => Response.json({ ...user, userId: 2 }), "invalidResponse"],
  ["different email", () => Response.json({ ...user, email: "different@example.test" }), "invalidResponse"],
  ["invalid email", () => Response.json({ ...user, email: "invalid" }), "confirmation"],
  ["inactive Me", () => Response.json({ ...user, status: "PENDING" }), "confirmation"],
  ["malformed Me", () => new Response("{"), "confirmation"],
  ["HTTP failure", () => Response.json({ code: "AUTH_ACCESS_TOKEN_INVALID" }, { status: 401 }), "confirmation"],
  ["network failure", () => { throw new TypeError("Failed to fetch") }, "confirmation"],
  ["expiry during Me", t => { t.mock.timers.tick(120000) }, "authentication"],
]) {
  test("accepted Google response with " + name + " during verification never commits", async t => {
    const env = fixture(t)
    const owner = await guest(env)
    env.replies.me = () => reply(t)
    const pending = env.callback(input)
    if (name === "HTTP failure") {
      await assert.rejects(pending, { kind, code: "AUTH_ACCESS_TOKEN_INVALID", status: 401 })
    } else await rejects(pending, kind)
    assert.equal(owner.getSnapshot().status, "anonymous")
    assert.equal(tokens.getAccessToken(), null)
    assert.equal(env.read().state, "blocked")
    assert.deepEqual(env.calls, confirmed)
  })
}

test("local login still compares the submitted email even when Login and Me agree", async t => {
  const env = fixture(t)
  const owner = await guest(env)
  await rejects(owner.actions.signIn({ ...credentials, email: "other@example.test" }), "invalidResponse")
  assert.equal(env.read().state, "blocked")
  assert.equal(tokens.getAccessToken(), null)
  assert.deepEqual(env.calls, login)
})

for (const [status, code] of [
  [400, "COMMON_VALIDATION_FAILED"],
  [400, "COMMON_MALFORMED_JSON"],
  [401, "AUTH_GOOGLE_CHALLENGE_INVALID"],
  [401, "AUTH_GOOGLE_ID_TOKEN_INVALID"],
  [401, "AUTH_GOOGLE_LOGIN_FAILED"],
  [403, "SECURITY_ACCESS_DENIED"],
  [409, "AUTH_EMAIL_ALREADY_EXISTS"],
  [409, "AUTH_GOOGLE_ACCOUNT_CONFLICT"],
  [429, "AUTH_RATE_LIMIT_EXCEEDED"],
  [503, "AUTH_GOOGLE_AUTH_DISABLED"],
  [503, "AUTH_GOOGLE_AUTH_UNAVAILABLE"],
  [503, "AUTH_RATE_LIMIT_UNAVAILABLE"],
]) {
  test("Google " + status + " " + code + " blocks restoration and permits a fresh explicit attempt", async t => {
    const env = fixture(t)
    const owner = await guest(env)
    env.replies[path] = () => Response.json({
      status, code, detail: input.credential, errors: [
        { field: "credential", message: input.credential }, { field: input.credential, message: "private" },
      ],
    }, { status, headers: { "Retry-After": "19", "Content-Type": "application/problem+json" } })
    await assert.rejects(env.callback(input), error => {
      assert.equal(error.name, "ApiError")
      assert.equal(error.status, status)
      assert.equal(error.code, code)
      assert.equal(error.retryAfterSeconds, status === 429 ? 19 : null)
      assert.ok(!("request" in error || "response" in error || "config" in error))
      assert.ok(!(String(error) + JSON.stringify(error)).includes(input.credential))
      return true
    })
    assert.equal(env.read().state, "blocked")
    assert.equal(owner.getSnapshot().status, "anonymous")
    env.resume()
    await owner.whenSettled()
    assert.deepEqual(env.calls, post)
    env.replies[path] = () => Response.json(result)
    await rejects(owner.actions.google.prepare(), "reloadRequired")
    await owner.dispose()
    const browser = Object.assign(new EventTarget(), { ...env.browser, document: new EventTarget() })
    install(browser)
    const next = await openGuest(env, browser)
    const callback = await prepare(env, next.actions.google, browser)
    await callback({ credential: "fresh.synthetic.credential" })
    assert.equal(env.read().state, "ready")
    assert.deepEqual(env.calls, [...post, ...confirmed])
  })
}

for (const [status, code, local = false] of [
  [401, "AUTH_LOGIN_FAILED"],
  [401, "AUTH_REFRESH_TOKEN_INVALID"],
  [409, "AUTH_GOOGLE_ACCOUNT_CONFLICT", true],
  [401, "AUTH_GOOGLE_LOGIN_FAILED", true],
  [400, "COMMON_MALFORMED_JSON", true],
  [403, "AUTH_GOOGLE_CHALLENGE_INVALID"],
  [401, "AUTH_GOOGLE_AUTH_DISABLED"],
  [409, "AUTH_UNKNOWN_CONFLICT"],
  [503, "AUTH_REFRESH_TOKEN_UNAVAILABLE"],
  [500, "AUTH_REFRESH_TOKEN_OPERATION_FAILED"],
  [500, "AUTH_GOOGLE_AUTH_OPERATION_FAILED"],
  [500, "COMMON_INTERNAL_SERVER_ERROR"],
  [502, undefined],
  [401, "AUTH_GOOGLE_LOGIN_FAILED "],
]) {
  test((local ? "local " : "Google ") + status + " " + code + " is inconclusive", async t => {
    const env = fixture(t)
    const owner = await guest(env)
    env.replies[local ? "login" : path] = () => Response.json({ code }, { status })
    await assert.rejects(local ? owner.actions.signIn(credentials) : env.callback(input), { status })
    assert.equal(env.read().state, "uncertain")
    assert.equal(owner.getSnapshot().notice, "auth.uncertain")
    assert.deepEqual(env.calls, local ? ["csrf", "login"] : post)
  })
}

for (const [name, reply] of [
  ["non-JSON media type", () => new Response('{"code":"AUTH_GOOGLE_LOGIN_FAILED"}', { status: 401 })],
  ["conflicting status", () => Response.json({ status: 500, code: "AUTH_GOOGLE_LOGIN_FAILED" }, { status: 401 })],
  ["detail only", () => Response.json({ detail: "AUTH_GOOGLE_LOGIN_FAILED" }, { status: 401 })],
  ["timeout", (request, t) => new Promise((resolve, reject) => {
    request.signal.addEventListener("abort", () => reject(request.signal.reason), { once: true })
    t.mock.timers.tick(10000)
  })],
]) {
  test(name + " cannot prove a completed Google rejection", async t => {
    const env = fixture(t)
    await guest(env)
    env.replies[path] = request => reply(request, t)
    await assert.rejects(env.callback(input), name === "timeout" ? { kind: "timeout" } : { status: 401 })
    assert.equal(env.read().state, "uncertain")
    assert.deepEqual(env.calls, post)
  })
}

test("lost Google response blocks guest, protected and automatic access through HMR and reload", async t => {
  const env = fixture(t)
  const owner = await guest(env)
  const gate = pause()
  env.replies[path] = async () => {
    await gate.wait()
    throw new TypeError("Failed to fetch")
  }
  const submitting = rejects(env.callback(input), "network")
  await gate.started
  const next = env.open({ env: enabled })
  const init = next.initialize(owner.dispose())
  assert.ok(env.held)
  assert.equal(next.getSnapshot().status, "initializing")
  gate.release()
  await Promise.all([init, submitting])
  assert.equal(env.read().state, "uncertain")
  const barrier = env.raw
  for (const current of [next, env.open({ env: enabled })]) {
    await current.initialize()
    t.mock.timers.tick(86400000)
    env.resume()
    await current.whenSettled()
    assert.equal(current.getSnapshot().notice, "auth.uncertain")
    assert.equal(current.getSnapshot().status, "unavailable")
    await rejects(current.actions.google.prepare(), "authentication")
    await rejects(current.actions.signIn(credentials), "authentication")
    await rejects(current.actions.signup(credentials), "authentication")
    await rejects(current.actions.signOut(), "authentication")
    await rejects(current.protectedApi.get("/fixtures/private"), "authentication")
    await current.dispose()
    assert.equal(env.raw, barrier)
  }
  assert.deepEqual(env.calls, post)
})

test("a live owner cannot recover or log out after a lost Google response", async t => {
  const env = fixture(t)
  const owner = await guest(env)
  env.replies[path] = () => { throw new TypeError("Failed to fetch") }
  await rejects(env.callback(input), "network")
  const barrier = env.raw
  assert.equal(env.read().state, "uncertain")
  env.resume()
  await rejects(owner.actions.signIn(credentials), "authentication")
  await rejects(owner.actions.google.prepare(), "authentication")
  await rejects(owner.actions.signOut(), "authentication")
  await rejects(owner.protectedApi.get("/fixtures/private"), "authentication")
  assert.equal(env.raw, barrier)
  assert.deepEqual(env.calls, post)
})

// Stop at the real transport boundaries. The final storage read before POST
// and the ready write are synchronous, so interrupt those in the same stack.
function interruptAt(t, env, phase, interrupt) {
  if (phase === "pending" || phase === "ready") {
    watchWrites(t, env, value => {
      if (value.kind === "login" && value.state === phase) interrupt()
    })
  } else if (phase === "before POST") {
    const storage = env.browser.localStorage
    env.replies.csrf = () => {
      t.mock.method(storage, "getItem", () => {
        interrupt()
        return env.raw
      }, { times: 1 })
    }
  } else if (phase === "accepted") {
    const id = api.interceptors.request.use(config => {
      if (config.url === "/auth/me") interrupt()
      return config
    })
    t.after(() => api.interceptors.request.eject(id))
  } else {
    const gate = pause()
    let signal
    if (phase === "queued") env.beforeGrant = gate.wait
    else {
      const reply = env.replies[phase]
      env.replies[phase] = async request => {
        signal = request.signal
        await gate.wait()
        return reply?.(request)
      }
    }
    return async () => {
      await gate.started
      interrupt()
      assert.equal(env.held, phase !== "queued")
      assert.equal(env.googleHeld, true)
      if (signal) assert.equal(signal.aborted, phase === "me")
      assert.equal(env.locks.length, 1)
      gate.release()
    }
  }
}

for (const [phase, calls, accepted] of [
  ["queued", [], false],
  ["pending", [], false],
  ["csrf", ["csrf"], false],
  ["before POST", ["csrf"], false],
  [path, post, true],
  ["accepted", post, true],
  ["me", confirmed, true],
  ["ready", confirmed, true],
]) {
  for (const operation of ["abort", "dispose", "logout"]) {
    test(operation + " during Google login at " + phase + " respects POST settlement and ownership", async t => {
      const env = fixture(t, blocked)
      const caller = new AbortController()
      const owner = await guest(env, caller.signal)
      env.client.setQueryData(["private"], "old")
      const statuses = []
      owner.subscribe(() => statuses.push(owner.getSnapshot().status))
      let ending
      let replacement
      let interrupted = false
      const pauseFlight = interruptAt(t, env, phase, () => {
        if (interrupted) return
        interrupted = true
        if (operation === "abort") caller.abort()
        if (operation === "dispose") {
          replacement = env.open({ env: enabled })
          ending = replacement.initialize(owner.dispose())
          assert.equal(replacement.getSnapshot().status, "initializing")
        }
        if (operation === "logout") {
          const logout = owner.actions.signOut()
          assert.equal(owner.actions.signOut(), logout)
          assert.equal(owner.getSnapshot().status, "loggingOut")
          assert.equal(env.client.getQueryData(["private"]), undefined)
          ending = accepted ? logout : rejects(logout, "cancelled")
        }
      })
      const pending = rejects(env.callback(input), "cancelled")
      if (pauseFlight) await pauseFlight()
      await pending
      await ending
      await owner.whenSettled()
      assert.ok(interrupted)
      assert.equal(env.googleHeld, false)
      assert.ok(!statuses.includes("authenticated"))
      assert.equal(tokens.getAccessToken(), null)
      assert.equal((replacement ?? owner).getSnapshot().status, "anonymous")
      const sentLogout = accepted && operation === "logout"
      assert.deepEqual(env.calls, sentLogout ? [...calls, "csrf", "logout"] : calls)
      assert.equal(env.read().kind, sentLogout ? "logout" : "login")
      assert.equal(env.read().state, "blocked")
      if (phase === "queued") assert.deepEqual(env.read(), blocked)
      if (replacement) {
        await replacement.actions.signIn(credentials)
        assert.equal(replacement.getSnapshot().status, "authenticated")
      }
    })
  }
}

for (const [name, reply, kind, state] of [
  ["lost", () => { throw new TypeError("Failed to fetch") }, "network", "uncertain"],
  ["malformed", () => new Response("{"), "invalidResponse", "uncertain"],
  ["echoed", () => Response.json({ ...result, accessToken: input.credential }), "invalidResponse", "uncertain"],
  ["rejected", () => Response.json({ code: "AUTH_GOOGLE_LOGIN_FAILED" }, { status: 401 }), "authentication", "blocked"],
]) {
  test("logout cannot use a " + name + " Google response to retire the previous cookie", async t => {
    const env = fixture(t, blocked)
    const owner = await guest(env)
    const gate = pause()
    env.replies[path] = async () => {
      await gate.wait()
      return reply()
    }
    const submitting = rejects(env.callback(input), kind)
    await gate.started
    const ending = rejects(owner.actions.signOut(), "cancelled")
    assert.ok(env.held)
    gate.release()
    await Promise.all([submitting, ending])
    assert.equal(env.read().kind, "login")
    assert.equal(env.read().state, state)
    assert.equal(tokens.getAccessToken(), null)
    assert.deepEqual(env.calls, post)
  })
}

test("logout queued for an accepted Google login cannot retire a replacement epoch", async t => {
  const env = fixture(t)
  const owner = await guest(env)
  const gate = pause()
  env.replies.me = gate.wait
  const submitting = rejects(env.callback(input), "cancelled")
  await gate.started
  const granted = pause()
  env.beforeGrant = granted.wait
  const ending = rejects(owner.actions.signOut(), "cancelled")
  gate.release()
  await granted.started
  const replacement = { ...record, revision: env.read().revision + 2 }
  env.raw = JSON.stringify(replacement)
  granted.release()
  await Promise.all([submitting, ending])
  assert.deepEqual(env.read(), replacement)
  assert.equal(owner.getSnapshot().notice, "auth.changed")
  assert.equal(tokens.getAccessToken(), null)
  assert.deepEqual(env.calls, confirmed)
})

for (const first of ["local", "google"]) {
  test(first + " reserves the flight before synchronous subscriber reentry", async t => {
    const env = fixture(t)
    const owner = await guest(env)
    const { signIn, google } = owner.actions
    let nested
    owner.subscribe(() => {
      if (owner.getSnapshot().status === "authenticating") nested = rejects(google.prepare(), "busy")
    })
    const pending = first === "local" ? signIn(credentials) : env.callback(input)
    assert.ok(nested)
    await Promise.all([pending, nested, rejects(signIn(credentials), "busy"), rejects(google.prepare(), "busy")])
    assert.deepEqual(env.calls, first === "local" ? login : confirmed)
    assert.equal(env.locks.length, 1)
  })
}

test("a guest CSRF operation excludes Google login without publishing an extra flight", async t => {
  const env = fixture(t)
  const owner = await guest(env)
  const gate = pause()
  env.replies.csrf = gate.wait
  env.replies.signup = () => Response.json({
    ...user, status: "PENDING", verificationDeliveryStatus: "SENT",
  }, { status: 201 })
  const pending = owner.actions.signup({ ...credentials, displayName: "Test" })
  await gate.started
  const before = owner.getSnapshot()
  await rejects(owner.actions.google.prepare(), "busy")
  assert.equal(owner.getSnapshot(), before)
  gate.release()
  await pending
  assert.deepEqual(env.calls, ["csrf", "signup"])
  assert.equal(env.raw, null)
})

for (const phase of ["authenticating", "authenticated"]) {
  test("subscriber failure at " + phase + " retires only the Google flight and preserves its error", async t => {
    const env = fixture(t)
    const owner = await guest(env)
    const statuses = []
    let nested
    const off = owner.subscribe(() => {
      const status = owner.getSnapshot().status
      if (status === phase) {
        nested = rejects(owner.actions.signIn(credentials), "busy")
        throw new DOMException(input.credential, "AbortError")
      }
      if (status === "anonymous") throw new Error("cleanup failure")
    })
    owner.subscribe(() => statuses.push(owner.getSnapshot().status))
    await assert.rejects(env.callback(input), {
      name: "ApiError", kind: "cancelled", message: "API request failed (cancelled)",
    })
    assert.ok(nested)
    await Promise.all([nested, owner.whenSettled()])
    off()
    assert.equal(statuses.at(-1), "anonymous")
    assert.equal(tokens.getAccessToken(), null)
    assert.equal(env.read()?.state, phase === "authenticated" ? "blocked" : undefined)
    assert.deepEqual(env.calls, phase === "authenticated" ? confirmed : [])
    await owner.actions.signIn(credentials)
    assert.equal(owner.getSnapshot().status, "authenticated")
  })
}

test("verified Google session uses application Bearers, scheduled rotation and one shared logout", async t => {
  const env = fixture(t)
  const owner = await guest(env)
  await env.callback(input)
  const initial = env.read()
  env.client.setQueryData(["private"], "current")
  const headers = []
  env.business = request => {
    headers.push(request.headers.get("Authorization"))
    return Response.json({ ok: true })
  }
  await owner.protectedApi.get("/fixtures/private")
  await rejects(owner.actions.google.prepare(), "busy")
  const gate = pause()
  env.replies.refresh = async request => {
    assert.equal(request.body, null)
    await gate.wait()
  }
  env.replies.me = request => {
    assert.equal(request.headers.get("Authorization"), "Bearer test.access.value")
  }
  t.mock.timers.tick(89999)
  assert.deepEqual(env.calls, [...confirmed, "GET"])
  t.mock.timers.tick(1)
  await gate.started
  assert.equal(owner.getSnapshot().status, "refreshing")
  await rejects(owner.actions.google.prepare(), "busy")
  env.resume()
  gate.release()
  await owner.whenSettled()
  assert.equal(owner.getSnapshot().expiresAt, now + 210000)
  assert.equal(env.read().epoch, initial.epoch)
  assert.equal(env.read().revision, initial.revision + 2)
  assert.equal(env.read().kind, "refresh")
  assert.equal(env.client.getQueryData(["private"]), "current")
  await owner.protectedApi.get("/fixtures/private")
  assert.deepEqual(headers, ["Bearer " + result.accessToken, "Bearer test.access.value"])
  const ending = owner.actions.signOut()
  assert.equal(owner.getSnapshot().status, "loggingOut")
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.client.getQueryData(["private"]), undefined)
  await rejects(owner.actions.google.prepare(), "busy")
  await ending
  assert.equal(owner.getSnapshot().logoutNotice, "auth.loggedOut")
  assert.equal(env.read().kind, "logout")
  assert.equal(env.read().state, "blocked")
  assert.deepEqual(env.calls, [...confirmed, "GET", ...rotation, "GET", "csrf", "logout"])
})

test("Google login can select and switch tenants, discarding old work and keeping the new tenant through Refresh", async t => {
  const env = fixture(t)
  const owner = await guest(env)
  await env.callback(input)
  const epoch = env.read().epoch
  const tenantA = tenantResult("101")
  const tenantB = tenantResult("102")
  const rotated = { ...tenantB, accessToken: "tenant.102.rotated" }
  env.replies["tenant-context"] = async request => {
    const { tenantId } = await request.json()
    const selectingA = tenantId === "101"
    assert.equal(request.headers.get("Authorization"),
      "Bearer " + (selectingA ? result.accessToken : tenantA.accessToken))
    return Response.json(selectingA ? tenantA : tenantB)
  }
  await owner.actions.selectTenant("101")
  assert.equal(owner.getSnapshot().scope, "TENANT")
  assert.equal(owner.getSnapshot().tenantId, "101")
  assert.equal(tokens.getAccessToken().accessToken, tenantA.accessToken)

  const oldResponse = pause()
  const oldKey = ["private", user.userId, "101"]
  env.client.setQueryData(oldKey, ["old data"])
  env.business = async request => {
    assert.equal(request.headers.get("Authorization"), "Bearer " + tenantA.accessToken)
    await oldResponse.wait()
    return Response.json(["late data"])
  }
  const discarded = rejects(owner.protectedApi.get("/fixtures/private", { replay: true }), "cancelled")
  await oldResponse.started
  await owner.actions.selectTenant("102")
  assert.equal(owner.getSnapshot().tenantId, "102")
  assert.equal(tokens.getAccessToken().accessToken, tenantB.accessToken)
  assert.equal(env.client.getQueryData(oldKey), undefined)
  assert.equal(env.read().epoch, epoch)
  const switchMarker = env.read().operation
  assert.equal(env.read().contextChange, switchMarker)
  oldResponse.release()
  await discarded

  const newKey = ["private", user.userId, "102"]
  env.client.setQueryData(newKey, ["new data"])
  const refreshing = pause()
  env.replies.refresh = async () => {
    await refreshing.wait()
    return Response.json(rotated)
  }
  t.mock.timers.tick(90000)
  await refreshing.started
  await rejects(owner.actions.selectTenant("101"), "busy")
  refreshing.release()
  await owner.whenSettled()
  assert.equal(owner.getSnapshot().tenantId, "102")
  assert.equal(tokens.getAccessToken().accessToken, rotated.accessToken)
  assert.deepEqual(env.client.getQueryData(newKey), ["new data"])
  assert.equal(env.read().epoch, epoch)
  assert.equal(env.read().contextChange, switchMarker)
  assert.deepEqual(env.calls, [...confirmed, ...selection, "GET", ...selection, ...rotation])
})

test("Logout waits for an in-flight tenant switch after Google login and prevents late publication", async t => {
  const env = fixture(t)
  const owner = await guest(env)
  await env.callback(input)
  env.replies["tenant-context"] = () => Response.json(tenantResult("101"))
  await owner.actions.selectTenant("101")

  const switched = pause()
  env.replies["tenant-context"] = async () => {
    await switched.wait()
    return Response.json(tenantResult("102"))
  }
  const cancelled = rejects(owner.actions.selectTenant("102"), "cancelled")
  await switched.started
  t.mock.timers.tick(90000)
  env.resume()
  const ending = owner.actions.signOut()
  const beforeLogout = [...confirmed, ...selection, "csrf", "tenant-context"]
  assert.deepEqual(env.calls, beforeLogout)
  assert.equal(owner.getSnapshot().status, "loggingOut")
  assert.equal(tokens.getAccessToken(), null)
  switched.release()
  await Promise.all([ending, cancelled])
  assert.equal(owner.getSnapshot().logoutNotice, "auth.loggedOut")
  assert.equal(owner.getSnapshot().tenantId, undefined)
  assert.equal(tokens.getAccessToken(), null)
  assert.deepEqual(env.calls, [...beforeLogout, "csrf", "logout"])
})

test("expiry hides a Google session and matching Refresh and Me cannot substitute another user", async t => {
  const env = fixture(t)
  const owner = await guest(env)
  await env.callback(input)
  env.client.setQueryData(["private"], "current")
  const other = { ...user, userId: 2 }
  env.replies.refresh = () => Response.json({ ...result, user: other })
  env.replies.me = () => Response.json(other)
  env.browser.document.hidden = true
  t.mock.timers.tick(120000)
  assert.equal(owner.getSnapshot().user, null)
  assert.equal(owner.getSnapshot().expired, true)
  assert.equal(tokens.getAccessToken(), null)
  env.browser.document.hidden = false
  env.resume()
  await owner.whenSettled()
  assert.equal(env.read().state, "blocked")
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.equal(env.client.getQueryData(["private"]), undefined)
  assert.deepEqual(env.calls, [...confirmed, ...rotation])
})

// Separate JS token stores and event targets, shared durable storage and lock queue.
// Drop all broadcasts to exercise lock-time reads and browser reconciliation.
async function secondTab(t, env) {
  const browser = Object.assign(new EventTarget(), {
    document: Object.assign(new EventTarget(), { hidden: false }),
    location: { origin }, crypto, isSecureContext: true,
    navigator: env.browser.navigator, localStorage: env.browser.localStorage,
  })
  install(browser)
  const otherTokens = await import("../src/features/auth/lib/accessToken.js?googleTab")
  const cache = new QueryClient()
  const owner = createAuthOwner(cache, { origin, browser, tokens: otherTokens, env: enabled })
  t.after(() => owner.dispose())
  await owner.initialize()
  return { owner, otherTokens, browser, cache }
}

test("a tab that misses a Google session's tenant switch discards the old tenant on its next request", async t => {
  const env = fixture(t)
  const owner = await guest(env)
  await env.callback(input)
  const tenantA = tenantResult("101")
  const tenantB = tenantResult("102")
  env.replies["tenant-context"] = () => Response.json(tenantA)
  await owner.actions.selectTenant("101")
  env.replies.refresh = () => Response.json(tenantA)
  const other = await secondTab(t, env)
  assert.equal(other.owner.getSnapshot().tenantId, "101")
  const oldKey = ["private", user.userId, "101"]
  other.cache.setQueryData(oldKey, ["old data"])
  const epoch = env.read().epoch

  env.replies["tenant-context"] = () => Response.json(tenantB)
  await owner.actions.selectTenant("102")
  assert.equal(env.read().epoch, epoch)
  assert.equal(other.owner.getSnapshot().tenantId, "101")
  await rejects(other.owner.protectedApi.get("/fixtures/private"), "authentication")
  assert.equal(other.owner.getSnapshot().user, null)
  assert.equal(other.otherTokens.getAccessToken(), null)
  assert.equal(other.cache.getQueryData(oldKey), undefined)
  assert.equal(owner.getSnapshot().tenantId, "102")
  assert.deepEqual(env.calls, [...confirmed, ...selection, ...rotation, ...selection])
})

for (const [first, event] of [["local", "storage"], ["google", "pageshow"], ["google", "focus"]]) {
  test(event + " retires the old " + first + " session on cross-tab login without adopting the new one", async t => {
    const env = fixture(t)
    const local = first === "local"
    const owner = local ? await openGuest(env) : await guest(env)
    const { owner: other, otherTokens, browser } = await secondTab(t, env)
    if (local) await owner.actions.signIn(credentials)
    else await env.callback(input)
    const initial = env.read()
    env.client.setQueryData(["private"], "old")
    const change = new Event(event)
    if (event === "storage") change.key = "tsunagu-work.auth.control"
    // The other guest observes the new epoch before explicitly replacing it.
    other.checkSession()
    if (local) {
      const callback = await prepare(env, other.actions.google, browser)
      await callback(input)
    } else await other.actions.signIn(credentials)
    const replacement = env.read()
    assert.notEqual(replacement.epoch, initial.epoch)
    assert.equal(replacement.revision, initial.revision + 2)
    assert.ok(tokens.getAccessToken())
    env.browser.dispatchEvent(change)
    assert.equal(tokens.getAccessToken(), null)
    assert.equal(owner.getSnapshot().user, null)
    assert.equal(env.client.getQueryData(["private"]), undefined)
    await rejects(owner.actions.signOut(), "authentication")
    assert.ok(otherTokens.getAccessToken())
    assert.deepEqual(env.read(), replacement)
    assert.deepEqual(env.calls, local ? [...login, ...confirmed] : [...confirmed, ...login])
  })
}

test("queued Google login misses the broadcast but cannot replace a local login under the lock", async t => {
  const env = fixture(t)
  await guest(env)
  const { owner: other, otherTokens } = await secondTab(t, env)
  const gate = pause()
  env.beforeWork = gate.wait
  const first = other.actions.signIn(credentials)
  await gate.started
  const second = rejects(env.callback(input), "cancelled")
  await Promise.resolve()
  assert.equal(env.locks.length, 2)
  assert.ok(env.held)
  gate.release()
  await Promise.all([first, second])
  assert.deepEqual(env.calls, login)
  assert.equal(tokens.getAccessToken(), null)
  assert.ok(otherTokens.getAccessToken())
  assert.equal(env.read().revision, 2)
  assert.equal(env.read().state, "ready")
})

for (const phase of ["csrf", path, "me"]) {
  test("unexpected replacement during " + phase + " cannot rebase or finish a pending Google login", async t => {
    const env = fixture(t)
    const owner = await guest(env)
    const gate = pause()
    const reply = env.replies[phase]
    env.replies[phase] = async () => {
      await gate.wait()
      return reply?.()
    }
    const pending = env.callback(input)
    await gate.started
    env.raw = JSON.stringify(record)
    if (phase !== "me") {
      const event = new Event("storage")
      event.key = "tsunagu-work.auth.control"
      env.browser.dispatchEvent(event)
    }
    gate.release()
    await assert.rejects(pending, { name: "ApiError" })
    assert.deepEqual(env.read(), record)
    assert.equal(owner.getSnapshot().status, "unavailable")
    assert.equal(tokens.getAccessToken(), null)
    assert.deepEqual(env.calls, phase === "csrf" ? ["csrf"] : phase === path ? post : confirmed)
  })
}

for (const phase of ["lock", "read", "pending write", "ready write", "ready read-back"]) {
  test("Google login fails closed on " + phase + " failure", async t => {
    const env = fixture(t)
    const owner = await guest(env)
    const storage = env.browser.localStorage
    if (phase === "lock") env.beforeGrant = () => { throw new Error("denied") }
    if (phase === "read") storage.getItem = () => { throw new Error("denied") }
    if (phase.endsWith("write")) {
      const write = storage.setItem
      storage.setItem = (key, value) => {
        if (phase === JSON.parse(value).state + " write") throw new Error("quota")
        write(key, value)
      }
    }
    if (phase === "ready read-back") {
      watchWrites(t, env, value => {
        if (value.state === "ready") storage.getItem = () => null
      })
    }
    const states = []
    owner.subscribe(() => states.push(owner.getSnapshot().status))
    await assert.rejects(env.callback(input), { name: "ApiError" })
    assert.equal(owner.getSnapshot().status, "unavailable")
    assert.ok(!states.includes("authenticated"))
    assert.equal(tokens.getAccessToken(), null)
    await rejects(owner.actions.google.prepare(), "authentication")
    assert.deepEqual(env.calls, phase.startsWith("ready") ? confirmed : [])
  })
}

test("abandoned Google pending login becomes uncertain without automatic recovery", async t => {
  const env = fixture(t)
  const owner = await guest(env)
  const write = env.browser.localStorage.setItem
  env.browser.localStorage.setItem = (key, value) => {
    if (JSON.parse(value).state !== "pending") throw new Error("quota")
    write(key, value)
  }
  env.replies[path] = () => { throw new TypeError("Failed to fetch") }
  await rejects(env.callback(input), "network")
  const pending = env.read()
  assert.equal(pending.state, "pending")
  await owner.dispose()
  env.browser.localStorage.setItem = write
  const next = env.open({ env: enabled })
  await next.initialize()
  assert.deepEqual(env.read(), { ...pending, state: "uncertain", revision: pending.revision + 1 })
  await rejects(next.actions.google.prepare(), "authentication")
  await rejects(next.actions.signIn(credentials), "authentication")
  assert.deepEqual(env.calls, post)
})
