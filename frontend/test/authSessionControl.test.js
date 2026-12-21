import assert from "node:assert/strict"
import { after, test } from "node:test"

const origin = "https://app.example.test"
const NativeRequest = globalThis.Request
globalThis.Request = class extends NativeRequest {
  constructor(url, options) {
    super(typeof url === "string" ? new URL(url, origin) : url, options)
  }
}
after(() => { globalThis.Request = NativeRequest })

const { createCoordinatedAuth } = await import("../src/features/auth/lib/refreshCoordinator.js")
const key = "tsunagu-work.auth.control"
const user = { userId: 17, email: "test@example.test", displayName: "Test", status: "ACTIVE" }
const credentials = { email: user.email, password: "fixture-only" }
const result = {
  accessToken: "test.access.value", tokenType: "Bearer", expiresIn: 30, user,
  scope: "ACCOUNT", tenantId: null,
}
const csrf = { headerName: "X-XSRF-TOKEN", parameterName: "_csrf", token: "test_csrf" }
const ready = {
  version: 1, epoch: crypto.randomUUID(), revision: 2, operation: crypto.randomUUID(),
  kind: "login", state: "ready",
}
let tabId = 0

function fails(promise, kind = "authentication") {
  return assert.rejects(promise, { name: "ApiError", kind })
}

function gate() {
  const entered = Promise.withResolvers()
  const released = Promise.withResolvers()
  return {
    entered: entered.promise, release: released.resolve,
    pause() {
      entered.resolve()
      return released.promise
    },
  }
}

// Model FIFO exclusive grants. Abort only removes requests that are still queued.
function lockManager() {
  let tail = Promise.resolve()
  const queue = []
  const locks = {
    held: false, grants: 0,
    next() {
      const queued = Promise.withResolvers()
      queue.push(queued)
      return queued.promise
    },
    request(name, options, work) {
      assert.equal(name, "tsunagu-work.auth")
      assert.deepEqual(Object.keys(options).sort(), ["mode", "signal"])
      assert.equal(options.mode, "exclusive")
      queue.shift()?.resolve()
      const { signal } = options
      const grant = Promise.withResolvers()
      function cancel() { grant.reject(signal.reason) }
      if (signal.aborted) cancel()
      else signal.addEventListener("abort", cancel, { once: true })
      const run = tail.then(async () => {
        signal.removeEventListener("abort", cancel)
        if (signal.aborted) return
        locks.held = true
        locks.grants++
        try {
          grant.resolve(await work())
        } catch (error) {
          grant.reject(error)
        } finally {
          locks.held = false
        }
      })
      tail = run
      return grant.promise
    },
  }
  return locks
}

function context(t, initial = ready) {
  const locks = lockManager()
  const writes = []
  const messages = []
  const calls = []
  const commits = []
  const env = {
    locks, calls, writes, messages, commits,
    raw: initial === null ? null : JSON.stringify(initial),
    record: () => JSON.parse(env.raw),
    replies: {},
  }
  const storage = {
    getItem(name) {
      assert.equal(name, key)
      if (env.readFailure) throw new Error("Storage denied")
      return env.raw
    },
    setItem(name, value) {
      assert.equal(locks.held, true)
      assert.equal(name, key)
      if (env.writeFailure === JSON.parse(value).state) throw new Error("Quota exceeded")
      writes.push(JSON.parse(value))
      env.raw = value
    },
  }

  env.tab = async (options = {}) => {
    // Distinct ESM instances give each tab its own real accessToken.js state.
    const tokens = await import(`../src/features/auth/lib/accessToken.js?tab=${++tabId}`)
    let current = null
    let listener
    let channel
    const changes = []
    const browser = {
      navigator: { locks }, localStorage: storage, crypto, location: { origin }, isSecureContext: true,
      addEventListener(type, callback) {
        assert.equal(type, "storage")
        listener = callback
      },
      removeEventListener(type, callback) {
        assert.equal(type, "storage")
        assert.equal(listener, callback)
        listener = null
      },
      BroadcastChannel: class {
        constructor(name) {
          assert.equal(name, key)
          channel = this
        }
        postMessage(message) {
          if (env.sendFailure) throw new Error("Unavailable")
          messages.push(message)
        }
        close() { channel = null }
      },
      ...options,
    }
    const auth = createCoordinatedAuth({
      getUser: () => current,
      onChange(session) {
        current = session?.user ?? null
        changes.push(session)
        env.onChange?.(session)
        if (session) commits.push([locks.held, env.record()?.state])
      },
    }, { browser, origin, tokens })
    t.after(auth.dispose)
    return {
      auth, changes, tokens,
      message: data => channel?.onmessage({ data }),
      storage: event => listener?.(event),
      cleaned: () => !listener && !channel,
    }
  }

  t.mock.method(globalThis, "fetch", async request => {
    const path = request.url.slice((origin + "/api/auth/").length)
    calls.push(path)
    assert.equal(locks.held, true)
    assert.ok(request.url === origin + "/api/auth/" + path)
    assert.equal(request.mode, "same-origin")
    assert.equal(request.redirect, "error")
    assert.equal(request.credentials, "same-origin")
    assert.equal(request.headers.has("Authorization"), path === "me")
    if (request.method === "POST") assert.ok(request.headers.get(csrf.headerName) === csrf.token)
    if (path === "refresh") assert.ok(request.body === null)
    if (["login", "refresh", "me"].includes(path)) assert.equal(env.record().state, "pending")
    const response = await env.replies[path]?.(request)
    if (response) return response
    if (path === "csrf") return Response.json(csrf)
    if (path === "logout") return new Response(null, { status: 204 })
    if (path === "me") return Response.json(user)
    if (path === "login" || path === "refresh") return Response.json(result)
    throw new Error("Unexpected request")
  })
  return env
}

test("explicit bootstrap writes only control IDs and commits after durable verification", async t => {
  const env = context(t, null)
  const { auth, tokens } = await env.tab()
  await fails(auth.request())
  assert.deepEqual(env.calls, [])
  await auth.login(credentials)
  assert.deepEqual(env.calls, ["csrf", "login", "me"])
  assert.deepEqual(env.commits, [[true, "ready"]])
  assert.deepEqual(env.messages, ["changed", "changed"])
  assert.equal(env.writes.length, 2)
  const [pending, final] = env.writes
  assert.deepEqual(Object.keys(pending).sort(), Object.keys(ready).sort())
  assert.deepEqual(pending, { ...ready, revision: 1, epoch: pending.epoch, operation: pending.operation, state: "pending" })
  assert.match(pending.epoch, /^[0-9a-f-]{36}$/)
  assert.match(pending.operation, /^[0-9a-f-]{36}$/)
  assert.notEqual(pending.epoch, pending.operation)
  assert.deepEqual(final, { ...pending, state: "ready", revision: 2 })
  assert.ok(tokens.getAccessToken())
  assert.equal(auth.blocked, false)
})

test("separate tabs rotate the latest shared cookie serially while local callers share one flight", async t => {
  const env = context(t)
  const a = await env.tab()
  const b = await env.tab()
  const post = gate()
  const me = gate()
  let cookie = 0
  const consumed = new Set()
  let reused = false
  async function rotate(wait) {
    const sent = cookie
    if (consumed.has(sent)) reused = true
    consumed.add(sent)
    if (wait) await wait()
    cookie++
  }
  // Negative control: overlapping dispatch reads the same cookie twice.
  const delay = gate()
  const old = rotate(delay.pause)
  await rotate()
  delay.release()
  await old
  assert.ok(reused)
  cookie = 0
  consumed.clear()
  reused = false

  env.replies.refresh = async () => {
    await rotate(cookie === 0 ? post.pause : null)
    return Response.json({ ...result, accessToken: "test.access." + cookie })
  }
  env.replies.me = async () => { if (cookie === 1) await me.pause() }
  const callers = [new AbortController(), new AbortController()]
  const waiting = callers.map(caller => fails(a.auth.request(caller.signal), "cancelled"))
  await post.entered
  const queued = env.locks.next()
  const second = b.auth.request()
  await queued
  callers.forEach(caller => caller.abort())
  await Promise.all(waiting)
  assert.equal(env.locks.grants, 1)
  post.release()
  await me.entered
  assert.deepEqual(env.calls, ["csrf", "refresh", "me"])
  assert.equal(env.record().state, "pending")
  assert.equal(a.tokens.getAccessToken(), null)
  me.release()
  await Promise.all([a.auth.whenSettled(), second])
  assert.equal(reused, false)
  assert.deepEqual([...consumed], [0, 1])
  assert.equal(env.record().epoch, ready.epoch)
  assert.equal(env.record().revision, 6)
  assert.equal(env.locks.grants, 2)
  assert.deepEqual(env.commits, [[true, "ready"], [true, "ready"]])
  assert.ok(a.tokens.getAccessToken().accessToken !== b.tokens.getAccessToken().accessToken)
})

for (const kind of ["login", "refresh"]) {
  test(`queued ${kind} cannot consume a replacement login cookie without notifications`, async t => {
    const env = context(t)
    const a = await env.tab()
    const b = await env.tab()
    const pause = gate()
    env.replies.login = pause.pause
    const login = a.auth.login(credentials)
    await pause.entered
    const queued = env.locks.next()
    const stale = fails(kind === "login" ? b.auth.login(credentials) : b.auth.request(), "cancelled")
    await queued
    pause.release()
    await Promise.all([login, stale])
    assert.notEqual(env.record().epoch, ready.epoch)
    assert.deepEqual(env.calls, ["csrf", "login", "me"])
    assert.equal(b.tokens.getAccessToken(), null)
    assert.ok(a.tokens.getAccessToken())
  })
}

test("login waits for refresh confirmation, and cannot be committed directly or reentrantly", async t => {
  const env = context(t)
  const { auth } = await env.tab()
  const second = await env.tab()
  const me = gate()
  env.replies.me = me.pause
  const first = auth.request()
  await me.entered
  const queued = env.locks.next()
  const next = second.auth.login(credentials)
  await queued
  assert.throws(() => auth.commitVerifiedLogin(auth.generation, {}, user), { kind: "busy" })
  await fails(auth.login(credentials), "busy")
  await fails(auth.getCsrfToken(), "busy")
  assert.equal(env.locks.grants, 1)
  me.release()
  await Promise.all([first, next])
  assert.deepEqual(env.calls, ["csrf", "refresh", "me", "csrf", "login", "me"])
  assert.equal(env.locks.grants, 2)
})

test("all participating CSRF paths hold one lock across acquisition and POST", async t => {
  const env = context(t, null)
  const tabs = await Promise.all(Array.from({ length: 4 }, () => env.tab()))
  const pause = gate()
  const pending = { ...user, status: "PENDING", verificationDeliveryStatus: "SENT" }
  env.replies.csrf = pause.pause
  env.replies.signup = () => Response.json(pending, { status: 201 })
  env.replies["resend-verification-code"] = () => Response.json(pending)
  env.replies["verify-email"] = () => Response.json({ ...user, emailVerifiedAt: "2026-12-15T00:00:00" })
  const signup = tabs[0].auth.signup({ ...credentials, displayName: "Test" })
  await pause.entered
  const other = [
    tabs[1].auth.verifyEmail({ ...credentials, code: "123456" }),
    tabs[2].auth.resendVerificationCode(credentials),
    tabs[3].auth.getCsrfToken(),
  ]
  await fails(tabs[0].auth.getCsrfToken(), "busy")
  assert.deepEqual(env.calls, ["csrf"])
  pause.release()
  await Promise.all([signup, ...other])
  assert.deepEqual(env.calls, ["csrf", "signup", "csrf", "verify-email", "csrf", "resend-verification-code", "csrf"])
  assert.equal(env.locks.grants, 4)
  assert.deepEqual(env.writes, [])
})

for (const action of ["login", "refresh", "invalidate", "dispose", "csrf"]) {
  test(`${action} cancellation while queued prevents dispatch`, async t => {
    const env = context(t)
    const holder = await env.tab()
    const { auth } = await env.tab()
    const pause = gate()
    env.replies.csrf = pause.pause
    const first = holder.auth.getCsrfToken()
    await pause.entered
    const queued = env.locks.next()
    const caller = new AbortController()
    const waiting = action === "login" ? auth.login(credentials, caller.signal) :
      action === "csrf" ? auth.getCsrfToken(caller.signal) : auth.request(caller.signal)
    await queued
    if (action === "invalidate") auth.invalidate(auth.generation)
    else if (action === "dispose") auth.dispose()
    else caller.abort()
    await fails(waiting, "cancelled")
    await auth.whenSettled()
    pause.release()
    await first
    assert.deepEqual(env.calls, ["csrf"])
    assert.equal(env.locks.grants, 1)
    assert.deepEqual(env.writes, [])
  })
}

test("a remaining waiter keeps a queued flight alive", async t => {
  const env = context(t)
  const a = await env.tab()
  const b = await env.tab()
  const pause = gate()
  env.replies.csrf = pause.pause
  const first = a.auth.getCsrfToken()
  await pause.entered
  const queued = env.locks.next()
  const caller = new AbortController()
  const waiting = b.auth.request(caller.signal)
  const remaining = b.auth.request()
  await queued
  caller.abort()
  await fails(waiting, "cancelled")
  pause.release()
  await Promise.all([first, remaining])
  assert.deepEqual(env.calls, ["csrf", "csrf", "refresh", "me"])
})

for (const phase of ["csrf", "login", "refresh", "me"]) {
  test(`invalidation during ${phase} keeps the lock until observed settlement`, async t => {
    const env = context(t)
    const { auth, tokens } = await env.tab()
    const pause = gate()
    env.replies[phase] = pause.pause
    const caller = new AbortController()
    const waiting = phase === "login" ? auth.login(credentials, caller.signal) : auth.request()
    await pause.entered
    if (phase === "login") caller.abort()
    else auth.invalidate(auth.generation)
    assert.equal(env.locks.held, true)
    assert.equal(env.record().state, "pending")
    pause.release()
    await fails(waiting, "cancelled")
    await auth.whenSettled()
    assert.equal(env.locks.held, false)
    assert.equal(env.record().state, "blocked")
    if (phase === "csrf") assert.deepEqual(env.calls, ["csrf"])
    assert.equal(tokens.getAccessToken(), null)
    assert.deepEqual(env.commits, [])
  })
}

for (const [name, reply, error] of [
  ["network", () => { throw new TypeError("Failed to fetch") }, "network"],
  ["malformed", () => Response.json({ ...result, expiresIn: 0 }), "invalidResponse"],
  ["internal", () => Response.json({ code: "AUTH_REFRESH_TOKEN_OPERATION_FAILED" }, { status: 500 }), "http"],
  ["unavailable", () => Response.json({ code: "AUTH_REFRESH_TOKEN_UNAVAILABLE" }, { status: 503 }), "http"],
]) {
  test(`${name} after dispatch remains uncertain across reload and explicit login`, async t => {
    const env = context(t)
    env.replies.refresh = reply
    const a = await env.tab()
    await fails(a.auth.request(), error)
    assert.equal(env.record().state, "uncertain")
    a.auth.dispose()
    const b = await env.tab()
    await fails(b.auth.request())
    await fails(b.auth.login(credentials))
    assert.throws(() => b.auth.commitVerifiedLogin(b.auth.generation, {}, user), { kind: "busy" })
    assert.equal(env.record().state, "uncertain")
    assert.deepEqual(env.calls, ["csrf", "refresh"])
    assert.equal(env.locks.held, false)
  })
}

test("a login timeout leaves an uncertainty barrier even when the caller has cancelled", async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] })
  const env = context(t, null)
  const { auth } = await env.tab()
  const caller = new AbortController()
  env.replies.login = request => new Promise((resolve, reject) => {
    request.signal.addEventListener("abort", () => reject(request.signal.reason), { once: true })
    caller.abort()
    assert.equal(request.signal.aborted, false)
    t.mock.timers.tick(10000)
  })
  await fails(auth.login(credentials, caller.signal), "timeout")
  assert.equal(env.record().state, "uncertain")
  await fails(auth.login(credentials))
  assert.deepEqual(env.calls, ["csrf", "login"])
})

for (const [status, code] of [
  [401, "AUTH_REFRESH_TOKEN_INVALID"],
  [403, "SECURITY_ACCESS_DENIED"],
  [429, "AUTH_RATE_LIMIT_EXCEEDED"],
  [503, "AUTH_RATE_LIMIT_UNAVAILABLE"],
]) {
  test(`${code} blocks automatic refresh until a verified login`, async t => {
    const env = context(t)
    env.replies.refresh = () => Response.json({ code }, { status, headers: { "Retry-After": "15" } })
    const { auth } = await env.tab()
    await assert.rejects(auth.request(), { status, code, retryAfterSeconds: status === 429 ? 15 : null })
    assert.equal(env.record().state, "blocked")
    const another = await env.tab()
    await fails(another.auth.request())
    await another.auth.login(credentials)
    assert.equal(env.record().state, "ready")
    assert.notEqual(env.record().epoch, ready.epoch)
    assert.deepEqual(env.calls, ["csrf", "refresh", "csrf", "login", "me"])
  })
}

for (const phase of ["identity", "email", "expiry", "confirmation"]) {
  test(`${phase} failure after a completed response never commits`, async t => {
    t.mock.timers.enable({ apis: ["Date"], now: 1800000000000 })
    const env = context(t)
    const { auth, tokens } = await env.tab()
    env.replies.me = () => {
      if (phase === "identity") return Response.json({ ...user, userId: 18 })
      if (phase === "expiry") t.mock.timers.tick(30000)
      if (phase === "confirmation") throw new TypeError("Failed to fetch")
    }
    const pending = phase === "email" ? auth.login({ ...credentials, email: "other@example.test" }) : auth.request()
    await fails(pending, phase === "confirmation" ? "network" : phase === "expiry" ? "authentication" : "invalidResponse")
    assert.equal(tokens.getAccessToken(), null)
    assert.equal(env.record().state, "blocked")
    assert.deepEqual(env.commits, [])
    assert.equal(env.calls.length, 3)
  })
}

test("simulated abandoned pending record is never recovered by lock acquisition or login", async t => {
  const env = context(t, { ...ready, revision: 3, kind: "refresh", state: "pending" })
  const a = await env.tab()
  await fails(a.auth.login(credentials))
  assert.equal(env.record().state, "uncertain")
  const b = await env.tab()
  await fails(b.auth.request())
  await fails(b.auth.login(credentials))
  assert.deepEqual(env.calls, [])
})

for (const [name, record] of [
  ["malformed JSON", "{"],
  ["unsupported version", JSON.stringify({ ...ready, version: 2 })],
  ["extra field", JSON.stringify({ ...ready, extra: true })],
  ["invalid epoch", JSON.stringify({ ...ready, epoch: "unknown" })],
  ["unsafe revision", JSON.stringify({ ...ready, revision: 2 ** 53 })],
  ["invalid state", JSON.stringify({ ...ready, state: "ok" })],
]) {
  test(`${name} prevents controller initialization`, async t => {
    const env = context(t)
    env.raw = record
    await fails(env.tab())
    assert.deepEqual(env.writes, [])
    assert.deepEqual(env.calls, [])
  })
}

for (const phase of ["read", "pending", "ready"]) {
  test(`storage failure at ${phase} fails closed`, async t => {
    const env = context(t)
    const { auth, tokens } = await env.tab()
    if (phase === "read") env.readFailure = true
    else env.writeFailure = phase
    await fails(auth.request())
    assert.equal(tokens.getAccessToken(), null)
    assert.equal(auth.blocked, true)
    assert.deepEqual(env.calls, phase === "ready" ? ["csrf", "refresh", "me"] : [])
    assert.deepEqual(env.commits, [])
    if (phase === "ready") {
      assert.equal(env.record().state, "pending")
      const b = await env.tab()
      await fails(b.auth.request())
      assert.equal(env.record().state, "uncertain")
    }
  })
}

for (const value of [null, JSON.stringify({ ...ready, revision: 1 }), JSON.stringify({ ...ready, epoch: crypto.randomUUID() })]) {
  test(`observed record deletion or replacement (${value === null ? "missing" : JSON.parse(value).revision})`, async t => {
    const env = context(t)
    const { auth, tokens, storage } = await env.tab()
    await auth.request()
    env.raw = value
    storage({ key: null })
    assert.equal(tokens.getAccessToken(), null)
    await fails(auth.login(credentials))
    assert.equal(env.calls.length, 3)
  })
}

test("advisory notifications re-read current state, never adopt an account or dispatch", async t => {
  const env = context(t)
  const a = await env.tab()
  const b = await env.tab()
  await a.auth.request()
  const before = a.auth.generation
  await b.auth.login(credentials)
  a.message({ state: "ready" })
  a.storage({ key: "unrelated" })
  assert.equal(a.auth.generation, before)
  a.message("changed")
  assert.equal(a.tokens.getAccessToken(), null)
  assert.equal(a.auth.generation, before + 1)
  a.message("changed")
  a.storage({ key, newValue: JSON.stringify(ready) })
  assert.equal(a.auth.generation, before + 1)
  await fails(a.auth.request())
  assert.equal(env.calls.length, 6)
  assert.ok(b.tokens.getAccessToken())
  b.message("changed")
  assert.equal(b.auth.blocked, false)
  await a.auth.login(credentials)
  a.storage({ key, newValue: null })
  a.message("changed")
  assert.ok(a.tokens.getAccessToken())
  assert.equal(env.calls.length, 9)
  a.auth.dispose()
  a.auth.dispose()
  assert.ok(a.cleaned())
  await fails(a.auth.request(), "cancelled")
})

for (const mode of ["unavailable", "constructor throws", "send throws"]) {
  test(`storage events invalidate even when BroadcastChannel is ${mode}`, async t => {
    const env = context(t)
    const options = mode === "unavailable" ? { BroadcastChannel: undefined } : {}
    if (mode === "constructor throws") {
      options.BroadcastChannel = class { constructor() { throw new Error("Unavailable") } }
    }
    env.sendFailure = mode === "send throws"
    const a = await env.tab(options)
    const b = await env.tab(options)
    await a.auth.request()
    await b.auth.login(credentials)
    a.storage({ key })
    assert.equal(a.tokens.getAccessToken(), null)
    assert.equal(a.auth.blocked, true)
    assert.equal(env.record().state, "ready")
    assert.deepEqual(env.messages, [])
    assert.deepEqual(env.commits, [[true, "ready"], [true, "ready"]])
    assert.equal(env.locks.held, false)
  })
}

test("a missed change is caught on reconciliation, and same-epoch rotation leaves other sessions intact", async t => {
  const env = context(t)
  const a = await env.tab()
  const b = await env.tab()
  await a.auth.request()
  const local = a.tokens.getAccessToken()
  await b.auth.request()
  a.message("changed")
  assert.ok(a.tokens.getAccessToken() === local)
  await b.auth.login(credentials)
  a.auth.reconcile()
  assert.equal(a.tokens.getAccessToken(), null)
  assert.equal(a.auth.blocked, true)
})

for (const [name, options] of [
  ["different port", { location: { origin: origin + ":5174" } }],
  ["insecure context", { isSecureContext: false }],
  ["no Web Locks", { navigator: {} }],
  ["no storage", { localStorage: null }],
  ["no secure UUIDs", { crypto: {} }],
  ["no storage events", { addEventListener: undefined }],
]) {
  test(`${name} fails closed`, async t => {
    const env = context(t)
    await fails(env.tab(options))
    assert.deepEqual(env.calls, [])
    assert.deepEqual(env.writes, [])
  })
}

test("explicit login failure is recoverable without adopting the previous account", async t => {
  const env = context(t)
  const a = await env.tab()
  const b = await env.tab()
  await a.auth.request()
  env.replies.login = () => Response.json({ code: "AUTH_LOGIN_FAILED" }, { status: 401 })
  await assert.rejects(b.auth.login(credentials), { code: "AUTH_LOGIN_FAILED", status: 401 })
  assert.equal(env.record().state, "blocked")
  a.message("changed")
  assert.equal(a.tokens.getAccessToken(), null)
  delete env.replies.login
  await b.auth.login(credentials)
  assert.ok(b.tokens.getAccessToken())
  assert.equal(env.record().state, "ready")
})

test("an established tab rejects a different identity even when Refresh and Me agree", async t => {
  const env = context(t)
  const { auth, tokens } = await env.tab()
  await auth.request()
  const different = { ...user, userId: 22 }
  env.replies.refresh = () => Response.json({ ...result, user: different })
  env.replies.me = () => Response.json(different)
  await fails(auth.request(), "invalidResponse")
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.record().state, "blocked")
})

test("a disposed owner observes late failure without clearing a replacement tab's verified token", async t => {
  const env = context(t)
  const a = await env.tab()
  const pause = gate()
  env.replies.refresh = pause.pause
  const old = a.auth.request()
  await pause.entered
  a.auth.dispose()
  assert.ok(a.cleaned())
  pause.release()
  await fails(old, "cancelled")
  const b = await env.tab()
  await b.auth.login(credentials)
  a.message("changed")
  a.storage({ key })
  assert.ok(b.tokens.getAccessToken())
  assert.equal(env.record().state, "ready")
})

test("a changed pending record cannot be overwritten after confirmation", async t => {
  const env = context(t)
  const { auth, tokens } = await env.tab()
  const pause = gate()
  env.replies.me = pause.pause
  const waiting = auth.request()
  await pause.entered
  const replacement = JSON.stringify({ ...ready, revision: 5, epoch: crypto.randomUUID() })
  env.raw = replacement
  pause.release()
  await fails(waiting)
  assert.equal(env.raw, replacement)
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(auth.blocked, true)
})

test("a conflicting storage event during CSRF cannot rebase the pending operation", async t => {
  const env = context(t)
  const tab = await env.tab()
  const pause = gate()
  env.replies.csrf = pause.pause
  const waiting = tab.auth.request()
  await pause.entered
  const replacement = JSON.stringify({ ...ready, revision: 6, kind: "refresh", operation: crypto.randomUUID() })
  env.raw = replacement
  tab.storage({ key })
  pause.release()
  await fails(waiting, "cancelled")
  assert.equal(env.raw, replacement)
  assert.deepEqual(env.calls, ["csrf"])
  assert.equal(tab.auth.blocked, true)
})

test("a CSRF participant discovering an abandoned rotation invalidates its local token", async t => {
  const env = context(t)
  const tab = await env.tab()
  await tab.auth.request()
  env.raw = JSON.stringify({ ...env.record(), revision: 5, operation: crypto.randomUUID(), state: "pending" })
  await fails(tab.auth.getCsrfToken())
  assert.equal(env.record().state, "uncertain")
  assert.equal(tab.tokens.getAccessToken(), null)
  assert.equal(env.calls.length, 3)
})

test("a lock request rejection cannot fall back to unlocked dispatch", async t => {
  const env = context(t)
  const { auth } = await env.tab({ navigator: { locks: { request() { throw new Error("Unavailable") } } } })
  await fails(auth.request(), "unknown")
  assert.equal(auth.blocked, true)
  assert.deepEqual(env.calls, [])
  assert.deepEqual(env.writes, [])
})

test("unsuccessful CSRF acquisition never dispatches login or leaves uncertain rotation", async t => {
  const env = context(t, null)
  env.replies.csrf = () => Response.json({ ...csrf, headerName: "Authorization" })
  const { auth } = await env.tab()
  await fails(auth.login(credentials), "invalidResponse")
  assert.equal(env.record().state, "blocked")
  assert.deepEqual(env.calls, ["csrf"])
})

test("metadata write failure during an uncertain outcome preserves the original error and pending barrier", async t => {
  const env = context(t)
  env.writeFailure = "uncertain"
  env.replies.refresh = () => { throw new TypeError("Failed to fetch") }
  const tab = await env.tab()
  await fails(tab.auth.request(), "network")
  assert.equal(env.record().state, "pending")
  env.writeFailure = null
  const next = await env.tab()
  await fails(next.auth.login(credentials))
  assert.equal(env.record().state, "uncertain")
  assert.deepEqual(env.calls, ["csrf", "refresh"])
})

async function restored(t) {
  const env = context(t)
  const tab = await env.tab()
  await tab.auth.request()
  env.calls.length = env.writes.length = 0
  return { ...tab, env }
}

test("logout retires the epoch and shares its barrier with synchronous reentry", async t => {
  const { auth, tokens, env } = await restored(t)
  const other = await env.tab()
  await other.auth.request()
  const before = env.record()
  const generation = auth.generation
  const post = gate()
  env.replies.logout = post.pause
  let nested
  env.onChange = () => { nested = auth.logout() }
  const first = auth.logout()
  delete env.onChange
  assert.equal(nested, first)
  assert.equal(auth.logout(), first)
  assert.equal(auth.generation, generation + 1)
  assert.equal(tokens.getAccessToken(), null)
  assert.ok(auth.blocked)
  await fails(auth.request())
  await fails(auth.getCsrfToken(), "busy")
  await fails(auth.login(credentials), "busy")
  await post.entered
  const pending = env.record()
  assert.notEqual(pending.epoch, before.epoch)
  assert.notEqual(pending.operation, before.operation)
  assert.deepEqual(pending, {
    ...before, epoch: pending.epoch, operation: pending.operation, revision: before.revision + 1,
    kind: "logout", state: "pending",
  })
  other.storage({ key })
  assert.equal(other.tokens.getAccessToken(), null)
  await fails(other.auth.request())
  let settled = false
  const waiting = auth.whenSettled().then(() => { settled = true })
  await fails(auth.login(credentials), "busy")
  assert.equal(settled, false)
  post.release()
  assert.equal(await first, undefined)
  await waiting
  assert.deepEqual(env.record(), { ...pending, state: "blocked", revision: pending.revision + 1 })
  await fails(auth.logout())
  await fails((await env.tab()).auth.request())
  assert.deepEqual(env.calls, ["csrf", "refresh", "me", "csrf", "logout"])
  await auth.login(credentials)
  assert.notEqual(env.record().epoch, pending.epoch)
  assert.equal(env.record().state, "ready")
})

for (const [status, code, state] of [
  [403, "SECURITY_ACCESS_DENIED", "blocked"],
  [429, "AUTH_RATE_LIMIT_EXCEEDED", "blocked"],
  [503, "AUTH_RATE_LIMIT_UNAVAILABLE", "blocked"],
  [503, "AUTH_REFRESH_TOKEN_UNAVAILABLE", "uncertain"],
  [500, "AUTH_REFRESH_TOKEN_OPERATION_FAILED", "uncertain"],
  [500, "AUTH_LOGOUT_OPERATION_FAILED", "uncertain"],
  [500, "COMMON_INTERNAL_SERVER_ERROR", "uncertain"],
  [401, "AUTH_REFRESH_TOKEN_INVALID", "uncertain"],
  [500, "AUTH_RATE_LIMIT_UNAVAILABLE", "uncertain"],
  [403, "UNKNOWN_CODE", "uncertain"],
]) {
  test(`logout ${status} ${code} persists ${state} and preserves the failure`, async t => {
    const { auth, env } = await restored(t)
    env.replies.logout = () => Response.json({ code }, { status, headers: { "Retry-After": "12" } })
    await assert.rejects(auth.logout(), { code, status, retryAfterSeconds: status === 429 ? 12 : null })
    assert.deepEqual(env.writes.map(item => item.state), ["pending", state])
    await fails(auth.request())
    await fails(auth.logout())
    const next = await env.tab()
    await fails(next.auth.request())
    if (state === "uncertain") await fails(next.auth.login(credentials))
    assert.deepEqual(env.calls, ["csrf", "logout"])
  })
}

for (const [phase, kind, state] of [
  ["csrf", "network", "blocked"],
  ["logout", "network", "uncertain"],
  ["logout", "timeout", "uncertain"],
  ["logout", "invalidResponse", "uncertain"],
]) {
  test(`${phase} ${kind} during logout persists ${state} without retry`, async t => {
    t.mock.timers.enable({ apis: ["setTimeout"] })
    const { auth, env } = await restored(t)
    env.replies[phase] = request => {
      if (kind === "network") throw new TypeError("Failed to fetch")
      if (kind === "invalidResponse") return Response.json({})
      return new Promise((resolve, reject) => {
        request.signal.addEventListener("abort", () => reject(request.signal.reason))
        t.mock.timers.tick(10000)
      })
    }
    await fails(auth.logout(), kind)
    assert.equal(env.record().state, state)
    assert.deepEqual(env.calls, phase === "csrf" ? ["csrf"] : ["csrf", "logout"])
  })
}

for (const phase of ["csrf", "refresh", "me", "standalone CSRF"]) {
  test(`logout during ${phase} waits outside the lock and prevents obsolete commits`, async t => {
    const { auth, env, tokens } = await restored(t)
    const pending = gate()
    const standalone = phase === "standalone CSRF"
    env.replies[standalone ? "csrf" : phase] = pending.pause
    const prior = fails(standalone ? auth.getCsrfToken() : auth.request(), "cancelled")
    await pending.entered
    const ending = auth.logout()
    assert.equal(tokens.getAccessToken(), null)
    await fails(auth.request())
    await fails(auth.login(credentials), "busy")
    assert.equal(env.locks.grants, 2)
    assert.ok(env.locks.held)
    pending.release()
    await Promise.all([prior, ending])
    const prefix = standalone || phase === "csrf" ? ["csrf"] :
      phase === "refresh" ? ["csrf", "refresh"] : ["csrf", "refresh", "me"]
    assert.deepEqual(env.calls, [...prefix, "csrf", "logout"])
    assert.equal(env.commits.length, 1)
    assert.equal(env.record().state, "blocked")
    assert.equal(env.record().kind, "logout")
    assert.equal(env.locks.grants, 3)
  })
}

test("logout cancels a queued rotation before its CSRF and POST", async t => {
  const { auth, tokens, env } = await restored(t)
  const holder = await env.tab()
  const csrfGate = gate()
  env.replies.csrf = csrfGate.pause
  const first = holder.auth.getCsrfToken()
  await csrfGate.entered
  const queued = env.locks.next()
  const renewal = fails(auth.request(), "cancelled")
  await queued
  const ending = auth.logout()
  assert.equal(tokens.getAccessToken(), null)
  await renewal
  assert.deepEqual(env.calls, ["csrf"])
  csrfGate.release()
  await Promise.all([first, ending])
  assert.deepEqual(env.calls, ["csrf", "csrf", "logout"])
  assert.deepEqual(env.writes.map(record => record.kind), ["logout", "logout"])
  assert.equal(env.record().state, "blocked")
})

test("a lost rotation response blocks queued logout and login", async t => {
  const { auth, env } = await restored(t)
  const post = gate()
  env.replies.refresh = async () => { await post.pause(); throw new TypeError("Failed to fetch") }
  const renewal = fails(auth.request(), "network")
  await post.entered
  const ending = fails(auth.logout())
  post.release()
  await Promise.all([ending, renewal])
  await fails(auth.login(credentials))
  assert.equal(env.record().kind, "refresh")
  assert.equal(env.record().state, "uncertain")
  assert.deepEqual(env.calls, ["csrf", "refresh"])
})

for (const kind of ["refresh", "login"]) {
  test(`queued logout rechecks a concurrent ${kind} without notifications`, async t => {
    const { auth, env } = await restored(t)
    const other = await env.tab()
    const post = gate()
    env.replies[kind] = post.pause
    const preceding = kind === "login" ? other.auth.login(credentials) : other.auth.request()
    await post.entered
    const queued = env.locks.next()
    const ending = auth.logout()
    await queued
    post.release()
    await preceding
    if (kind === "login") {
      await fails(ending, "cancelled")
      assert.ok(other.tokens.getAccessToken())
      assert.equal(env.record().kind, "login")
      assert.equal(env.record().state, "ready")
      assert.deepEqual(env.calls, ["csrf", "login", "me"])
    } else {
      await ending
      assert.deepEqual(env.calls, ["csrf", "refresh", "me", "csrf", "logout"])
    }
  })
}

test("logout cannot adopt a new epoch observed while waiting for a predecessor", async t => {
  const { auth, env, storage } = await restored(t)
  const other = await env.tab()
  const gate1 = gate()
  const gate2 = gate()
  env.replies.login = gate1.pause
  env.replies.csrf = () => env.record().kind === "login" ? undefined : gate2.pause()
  const prior = fails(auth.getCsrfToken(), "cancelled")
  await gate2.entered
  const queued = env.locks.next()
  const login = other.auth.login(credentials)
  await queued
  const ending = fails(auth.logout(), "cancelled")
  gate2.release()
  await gate1.entered
  storage({ key })
  gate1.release()
  await Promise.all([prior, login, ending])
  assert.deepEqual(env.calls, ["csrf", "csrf", "login", "me"])
  assert.equal(env.record().kind, "login")
  assert.equal(env.record().state, "ready")
  await fails(auth.logout())
})

for (const phase of ["lock", "corrupt", "pending", "blocked", "uncertain"]) {
  test(`logout fails closed on ${phase} failure without retrying or resetting storage`, async t => {
    const { auth, env, tokens } = await restored(t)
    if (phase === "lock") env.locks.request = () => { throw new Error("Unavailable") }
    else if (phase === "corrupt") env.raw = "{"
    else env.writeFailure = phase
    if (phase === "uncertain") env.replies.logout = () => { throw new TypeError("Failed to fetch") }
    const raw = env.raw
    await fails(auth.logout(), phase === "lock" ? "unknown" : phase === "uncertain" ? "network" : "authentication")
    assert.equal(tokens.getAccessToken(), null)
    assert.equal(auth.controlStatus, "unavailable")
    await fails(auth.request())
    await fails(auth.login(credentials))
    if (phase === "uncertain" || phase === "blocked") {
      assert.equal(env.record().state, "pending")
      env.writeFailure = null
      await fails((await env.tab()).auth.login(credentials))
      assert.equal(env.record().state, "uncertain")
      assert.deepEqual(env.calls, ["csrf", "logout"])
    } else {
      assert.equal(env.raw, raw)
      assert.deepEqual(env.calls, [])
    }
  })
}

test("replacement during logout CSRF prevents POST and any final write", async t => {
  const { auth, env } = await restored(t)
  const csrfGate = gate()
  env.replies.csrf = csrfGate.pause
  const ending = fails(auth.logout())
  await csrfGate.entered
  const replacement = JSON.stringify({ ...ready, epoch: crypto.randomUUID(), revision: 9 })
  env.raw = replacement
  csrfGate.release()
  await ending
  assert.equal(env.raw, replacement)
  assert.equal(auth.controlStatus, "unavailable")
  assert.deepEqual(env.calls, ["csrf"])
})

test("a ready logout record is never valid", async t => {
  const env = context(t, { ...ready, kind: "logout" })
  await fails(env.tab())
  assert.deepEqual(env.writes, [])
})

test("an observed pending logout cannot be replaced by a rotation in its epoch", async t => {
  const pending = { ...ready, kind: "logout", state: "pending" }
  const env = context(t, pending)
  const tab = await env.tab()
  env.raw = JSON.stringify({ ...ready, revision: 4, kind: "refresh", operation: crypto.randomUUID() })
  tab.storage({ key })
  assert.equal(tab.auth.controlStatus, "unavailable")
  await fails(tab.auth.request())
  await fails(tab.auth.login(credentials))
  assert.deepEqual(env.calls, [])
  assert.deepEqual(env.writes, [])
})

test("simultaneous logout from two owners dispatches once and retires queued login", async t => {
  const { auth, env } = await restored(t)
  const second = await env.tab()
  const guest = await env.tab()
  await second.auth.request()
  const post = gate()
  env.replies.logout = post.pause
  const first = auth.logout()
  await post.entered
  const duplicate = fails(second.auth.logout(), "cancelled")
  const queuedLogin = fails(guest.auth.login(credentials), "cancelled")
  post.release()
  await Promise.all([first, duplicate, queuedLogin])
  assert.deepEqual(env.calls, ["csrf", "refresh", "me", "csrf", "logout"])
  assert.equal(env.record().state, "blocked")
  assert.equal(second.tokens.getAccessToken(), null)
})

// --- Reload during an automatic rotation (P0 rehearsal reproduction) ---

// A document that disappears cannot run its failure path. The record it last
// persisted remains, and the lock is released. Model that with a fresh lock manager.
for (const phase of ["csrf", "refresh", "me"]) {
  test(`a document lost during the rotation ${phase} phase leaves an orphan that blocks the next load`, async t => {
    const env = context(t)
    const tab = await env.tab()
    const pause = gate()
    env.replies[phase] = pause.pause
    const lost = tab.auth.request()
    await pause.entered
    const persisted = env.record()
    assert.deepEqual(persisted, { ...persisted, kind: "refresh", state: "pending", epoch: ready.epoch, revision: 3 })
    const reload = context(t, persisted)
    const next = await reload.tab()
    await fails(next.auth.request())
    assert.deepEqual(reload.record(), { ...persisted, state: "uncertain", revision: 4 })
    assert.deepEqual(reload.calls, [])
    assert.equal(next.auth.recoverable, true)
    // The lost document never observes its own outcome.
    pause.release()
    await Promise.allSettled([lost])
  })
}

async function uncertainRefresh(t) {
  const env = context(t)
  env.replies.refresh = () => { throw new TypeError("Failed to fetch") }
  const tab = await env.tab()
  await fails(tab.auth.request(), "network")
  assert.equal(env.record().state, "uncertain")
  env.replies.refresh = null
  env.calls.length = env.writes.length = 0
  return { ...tab, env, uncertain: env.record() }
}

test("explicit recovery retires the uncertain epoch with one logout and allows a verified login", async t => {
  const { auth, env, uncertain, tokens } = await uncertainRefresh(t)
  assert.equal(auth.recoverable, true)
  await auth.recover()
  assert.deepEqual(env.calls, ["csrf", "logout"])
  const [pending, final] = env.writes
  assert.equal(env.writes.length, 2)
  assert.deepEqual(pending, {
    version: 1, epoch: pending.epoch, revision: uncertain.revision + 1, operation: pending.operation,
    kind: "logout", state: "pending",
  })
  assert.notEqual(pending.epoch, uncertain.epoch)
  assert.notEqual(pending.operation, uncertain.operation)
  assert.deepEqual(final, { ...pending, state: "blocked", revision: pending.revision + 1 })
  assert.equal(auth.recoverable, false)
  assert.equal(tokens.getAccessToken(), null)
  // Recovery never rotates. A rotation still needs a new verified login.
  await fails(auth.request())
  await auth.login(credentials)
  assert.equal(env.record().state, "ready")
  assert.deepEqual(env.calls, ["csrf", "logout", "csrf", "login", "me"])
})

test("tenant context uncertainty is recoverable through the same Family logout", async t => {
  const env = context(t, { ...ready, kind: "tenant-context", state: "uncertain", revision: 9 })
  const tab = await env.tab()
  assert.equal(tab.auth.recoverable, true)
  await tab.auth.recover()
  assert.deepEqual(env.calls, ["csrf", "logout"])
  assert.equal(env.record().state, "blocked")
})

for (const record of [
  { ...ready, kind: "login", state: "uncertain" },
  { ...ready, kind: "refresh", state: "blocked" },
  { ...ready, kind: "refresh", state: "ready" },
  { ...ready, kind: "refresh", state: "pending" },
  null,
]) {
  test(`recovery is refused for ${record ? `${record.kind} ${record.state}` : "a missing"} record`, async t => {
    const env = context(t, record)
    const tab = await env.tab()
    assert.equal(tab.auth.recoverable, false)
    await fails(tab.auth.recover())
    assert.deepEqual(env.calls, [])
    assert.deepEqual(env.writes, [])
    if (record?.kind === "login") await fails(tab.auth.login(credentials))
  })
}

for (const [name, reply, kind] of [
  ["CSRF rejection", () => Response.json({ code: "SECURITY_ACCESS_DENIED" }, { status: 403 }), "forbidden"],
  ["rate limit", () => Response.json({ code: "AUTH_RATE_LIMIT_EXCEEDED" }, { status: 429, headers: { "Retry-After": "30" } }), "rateLimit"],
  ["Redis failure", () => Response.json({ code: "AUTH_REFRESH_TOKEN_UNAVAILABLE" }, { status: 503 }), "http"],
  ["internal failure", () => Response.json({ code: "AUTH_LOGOUT_OPERATION_FAILED" }, { status: 500 }), "http"],
  ["network failure", () => { throw new TypeError("Failed to fetch") }, "network"],
  ["unexpected success body", () => Response.json({ ok: true }), "invalidResponse"],
]) {
  test(`recovery ${name} keeps login blocked, never retries and stays explicitly recoverable`, async t => {
    const { auth, env } = await uncertainRefresh(t)
    env.replies.logout = reply
    await fails(auth.recover(), kind)
    const failed = env.record()
    assert.equal(failed.kind, "logout")
    assert.equal(failed.state, "uncertain")
    assert.deepEqual(env.calls, ["csrf", "logout"])
    await fails(auth.login(credentials))
    await fails(auth.request())
    assert.deepEqual(env.calls, ["csrf", "logout"])
    // Only another explicit request may try again.
    assert.equal(auth.recoverable, true)
    env.replies.logout = null
    await auth.recover()
    assert.equal(env.record().state, "blocked")
    assert.deepEqual(env.calls, ["csrf", "logout", "csrf", "logout"])
  })
}

test("a recovery timeout is uncertain even when no caller is waiting", async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] })
  const { auth, env } = await uncertainRefresh(t)
  env.replies.logout = request => new Promise((resolve, reject) => {
    request.signal.addEventListener("abort", () => reject(request.signal.reason), { once: true })
    t.mock.timers.tick(10000)
  })
  await fails(auth.recover(), "timeout")
  assert.equal(env.record().state, "uncertain")
  assert.deepEqual(env.calls, ["csrf", "logout"])
})

test("recovery that fails before dispatch leaves the original uncertainty untouched", async t => {
  const { auth, env, uncertain } = await uncertainRefresh(t)
  env.replies.csrf = () => { throw new TypeError("Failed to fetch") }
  await fails(auth.recover(), "network")
  assert.deepEqual(env.record(), uncertain)
  assert.deepEqual(env.writes, [])
  assert.deepEqual(env.calls, ["csrf"])
  assert.equal(auth.recoverable, true)
})

test("a storage failure before dispatch prevents the recovery POST and fails closed", async t => {
  const { auth, env, uncertain } = await uncertainRefresh(t)
  env.writeFailure = "pending"
  await fails(auth.recover())
  assert.deepEqual(env.record(), uncertain)
  assert.deepEqual(env.calls, ["csrf"])
  assert.equal(auth.controlStatus, "unavailable")
  assert.equal(auth.recoverable, false)
})

test("duplicate recovery requests share one barrier and dispatch once", async t => {
  const { auth, env } = await uncertainRefresh(t)
  const post = gate()
  env.replies.logout = post.pause
  const first = auth.recover()
  await post.entered
  await fails(auth.recover(), "busy")
  await fails(auth.login(credentials), "busy")
  await fails(auth.getCsrfToken(), "busy")
  post.release()
  await first
  assert.deepEqual(env.calls, ["csrf", "logout"])
})

test("a stale recovery intent from another tab cannot dispatch a second logout", async t => {
  const { auth, env } = await uncertainRefresh(t)
  const other = await env.tab()
  assert.equal(other.auth.recoverable, true)
  const csrfGate = gate()
  env.replies.csrf = csrfGate.pause
  const first = auth.recover()
  await csrfGate.entered
  // Both intents target the same record. Only the lock-time read can tell them apart.
  const queued = env.locks.next()
  const stale = fails(other.auth.recover(), "cancelled")
  await queued
  csrfGate.release()
  await Promise.all([first, stale])
  assert.deepEqual(env.calls, ["csrf", "logout"])
  assert.equal(env.record().state, "blocked")
  assert.equal(other.auth.controlStatus, "blocked")
  await other.auth.login(credentials)
  assert.equal(env.record().state, "ready")
})

test("observers follow recovery toward termination only", async t => {
  const { auth, env, uncertain } = await uncertainRefresh(t)
  const observer = await env.tab()
  await auth.recover()
  observer.storage({ key })
  assert.equal(observer.auth.controlStatus, "blocked")
  assert.equal(observer.tokens.getAccessToken(), null)

  // An observer that saw the uncertainty refuses any non-logout successor.
  for (const forged of [
    { ...uncertain, revision: uncertain.revision + 1, operation: crypto.randomUUID(), state: "ready" },
    { ...uncertain, revision: uncertain.revision + 1, epoch: crypto.randomUUID(), operation: crypto.randomUUID(), kind: "login", state: "ready" },
    { ...uncertain, revision: uncertain.revision + 1, operation: crypto.randomUUID(), kind: "logout", state: "pending" },
  ]) {
    const isolated = context(t, uncertain)
    const tab = await isolated.tab()
    isolated.raw = JSON.stringify(forged)
    tab.storage({ key })
    assert.equal(tab.auth.controlStatus, "unavailable", JSON.stringify(forged))
    await fails(tab.auth.login(credentials))
    assert.deepEqual(isolated.calls, [])
  }
})

test("an abandoned recovery leaves an uncertain logout that only another explicit recovery can end", async t => {
  const { env } = await uncertainRefresh(t)
  const orphan = {
    ...env.record(), revision: env.record().revision + 1, epoch: crypto.randomUUID(),
    operation: crypto.randomUUID(), kind: "logout", state: "pending",
  }
  const reload = context(t, orphan)
  const next = await reload.tab()
  await fails(next.auth.login(credentials))
  assert.deepEqual(reload.record(), { ...orphan, state: "uncertain", revision: orphan.revision + 1 })
  assert.equal(next.auth.recoverable, true)
  await next.auth.recover()
  assert.equal(reload.record().state, "blocked")
  assert.deepEqual(reload.calls, ["csrf", "logout"])
})

test("disposal before recovery dispatch never sends the logout", async t => {
  const { auth, env, uncertain } = await uncertainRefresh(t)
  const csrfGate = gate()
  env.replies.csrf = csrfGate.pause
  const pending = auth.recover()
  await csrfGate.entered
  auth.dispose()
  csrfGate.release()
  await fails(pending, "cancelled")
  assert.deepEqual(env.calls, ["csrf"])
  assert.deepEqual(env.record(), uncertain)
})

test("a received recovery is recorded even if the owner closes before settlement", async t => {
  const { auth, env } = await uncertainRefresh(t)
  const post = gate()
  env.replies.logout = async () => {
    await post.pause()
    return new Response(null, { status: 204 })
  }
  const pending = auth.recover()
  await post.entered
  auth.dispose()
  post.release()
  await pending
  assert.equal(env.record().state, "blocked")
  assert.deepEqual(env.calls, ["csrf", "logout"])
})
