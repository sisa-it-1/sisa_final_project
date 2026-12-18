import assert from "node:assert/strict"
import { getEventListeners } from "node:events"
import { after, afterEach, test } from "node:test"

// Resolve relative URLs as a browser would. All Fetch calls are intercepted.
const NativeRequest = globalThis.Request
const origin = "https://app.example.test"
globalThis.Request = class extends NativeRequest {
  constructor(url, options) {
    super(typeof url === "string" ? new URL(url, origin) : url, options)
  }
}
after(() => { globalThis.Request = NativeRequest })

const { createRefreshCoordinator } = await import("../src/features/auth/lib/refreshCoordinator.js")
const authApi = await import("../src/features/auth/api/authApi.js")
const { ApiError } = await import("../src/api/errors.js")
const store = await import("../src/features/auth/lib/accessToken.js")
afterEach(store.clearAccessToken)

const user = { userId: 1, email: "test@example.test", status: "ACTIVE", displayName: "Test" }
const latest = { ...user, displayName: "Updated" }
const other = { ...user, userId: 2, email: "other@example.test" }
const payload = {
  accessToken: "test.new.value", tokenType: "Bearer", expiresIn: 37, user,
  scope: "ACCOUNT", tenantId: null,
}

function candidate(accessToken = payload.accessToken) {
  return store.createAccessToken({ ...payload, accessToken }, Date.now())
}

function refreshedSession(profile = user) {
  return { candidate: candidate(), user: profile, context: { scope: payload.scope, tenantId: payload.tenantId } }
}

function delayed() {
  const started = Promise.withResolvers()
  const reply = Promise.withResolvers()
  return {
    started: started.promise,
    respond(...args) {
      started.resolve(args)
      return reply.promise
    },
    resolve: reply.resolve,
    reject: reply.reject,
  }
}

function setup(t, {
  existing = null,
  refresh = () => refreshedSession(),
  getMe = () => latest,
  onChange,
} = {}) {
  if (existing) store.setAccessToken(candidate("old.test.value"))
  let current = existing
  const changes = []
  const owner = {
    getUser: () => current,
    onChange(session) {
      current = session?.user ?? null
      changes.push(session)
      onChange?.(session)
    },
  }
  const api = { refresh: t.mock.fn(refresh), getMe: t.mock.fn(getMe) }
  const coordinator = createRefreshCoordinator(owner, api)
  function counts(refreshes, confirmations) {
    assert.equal(api.refresh.mock.callCount(), refreshes)
    assert.equal(api.getMe.mock.callCount(), confirmations)
  }
  return { coordinator, changes, counts }
}

function fails(promise, kind) {
  return assert.rejects(promise, { name: "ApiError", kind })
}

function listeners(signal) {
  return getEventListeners(signal, "abort").length
}

function stubFetch(t, refresh, me) {
  const calls = []
  t.mock.method(globalThis, "fetch", request => {
    const path = request.url.slice(origin.length)
    calls.push(request.method + " " + path)
    if (path === "/api/auth/csrf") {
      return Response.json({ headerName: "X-XSRF-TOKEN", parameterName: "_csrf", token: "test" })
    }
    if (path === "/api/auth/refresh") return refresh()
    if (path === "/api/auth/me") return me()
    throw new Error("Unexpected request")
  })
  return calls
}

const rotation = ["GET /api/auth/csrf", "POST /api/auth/refresh"]
const confirmation = "GET /api/auth/me"

for (const size of [1, 2, 100]) {
  test(`${size} callers share a single Axios rotation and confirmation`, async t => {
    const response = delayed()
    const calls = stubFetch(t, () => Response.json(payload), response.respond)
    const { coordinator, changes, counts } = setup(t, authApi)
    const waiters = Array.from({ length: size }, () => coordinator.request())
    assert.equal(coordinator.active, true)
    await response.started
    assert.equal(store.getAccessToken(), null)
    assert.equal(changes.length, 0)
    response.resolve(Response.json({ ...latest, email: " TEST@example.test ", extra: true }))
    const sessions = await Promise.all(waiters)
    assert.ok(sessions.every(session => session === changes[0]))
    assert.deepEqual(changes, [{
      user: { ...latest, email: " TEST@example.test " }, expiresAt: store.getAccessToken().expiresAt,
      scope: "ACCOUNT", tenantId: null,
    }])
    assert.ok(store.getAccessToken().accessToken === payload.accessToken)
    assert.equal(coordinator.active, false)
    assert.equal(coordinator.blocked, false)
    counts(1, 1)
    assert.deepEqual(calls, [...rotation, confirmation])
  })
}

test("a synchronous reentrant caller joins, a later request starts a new flight", async t => {
  let nested
  const { coordinator, counts } = setup(t, {
    refresh() {
      nested ??= coordinator.request()
      return refreshedSession()
    },
  })
  const session = await coordinator.request()
  assert.equal(await nested, session)
  counts(1, 1)
  await coordinator.request()
  counts(2, 2)
})

test("a caller during Me joins without replacing the existing token early", async t => {
  const me = delayed()
  const { coordinator, counts } = setup(t, { existing: user, getMe: me.respond })
  const previous = store.getAccessToken()
  const first = coordinator.request()
  await me.started
  const second = coordinator.request()
  assert.ok(store.getAccessToken() === previous)
  me.resolve({ ...latest, extra: true })
  assert.equal(await first, await second)
  assert.deepEqual((await first).user, latest)
  assert.ok(store.getAccessToken() !== previous)
  counts(1, 1)
})

test("the default API rejects malformed rotation responses without retry", async t => {
  const calls = stubFetch(t, () => Response.json({ ...payload, expiresIn: 0 }))
  const changes = []
  const coordinator = createRefreshCoordinator({
    getUser: () => null,
    onChange: session => changes.push(session),
  })
  await fails(coordinator.request(), "invalidResponse")
  await fails(coordinator.request(), "authentication")
  assert.deepEqual(changes, [null])
  assert.deepEqual(calls, rotation)
})

test("a stored token without an owner identity cannot be treated as initial restoration", async t => {
  store.setAccessToken(candidate())
  const { coordinator, counts } = setup(t)
  await fails(coordinator.request(), "authentication")
  assert.equal(coordinator.blocked, true)
  assert.equal(store.getAccessToken(), null)
  counts(0, 0)
})

for (const [name, refreshed, me, existing = user, confirmations = 1] of [
  ["different Me ID", user, { ...latest, userId: 2 }],
  ["different Me email", user, { ...latest, email: other.email }],
  ["different established ID", user, latest, { ...user, userId: 2 }],
  ["different established email", user, latest, { ...user, email: other.email }],
  ["inactive Refresh", { ...user, status: "PENDING" }, latest, user, 0],
  ["malformed Refresh", { ...user, userId: 0 }, latest, user, 0],
  ["inactive Me", user, { ...latest, status: "SUSPENDED" }],
  ["missing Me name", user, { ...latest, displayName: undefined }],
  ["invalid matching emails", { ...user, email: " " }, { ...latest, email: " " }, null, 0],
]) {
  test(`${name} prevents commitment and blocks replacement`, async t => {
    const { coordinator, changes, counts } = setup(t, {
      existing, refresh: () => refreshedSession(refreshed), getMe: () => me,
    })
    await fails(coordinator.request(), "invalidResponse")
    await fails(coordinator.request(), "authentication")
    assert.deepEqual(changes, [null])
    assert.equal(store.getAccessToken(), null)
    counts(1, confirmations)
  })
}

test("an invalid candidate never reaches Me", async t => {
  const { coordinator, counts } = setup(t, {
    refresh: () => ({ ...refreshedSession(), candidate: { ...candidate(), accessToken: "invalid" } }),
  })
  await fails(coordinator.request(), "authentication")
  assert.equal(coordinator.blocked, true)
  counts(1, 0)
})

test("expiry during Me prevents commitment", async t => {
  t.mock.timers.enable({ apis: ["Date"], now: 1800000000000 })
  const me = delayed()
  const { coordinator, changes, counts } = setup(t, { existing: user, getMe: me.respond })
  const waiting = coordinator.request()
  await me.started
  t.mock.timers.tick(37000)
  me.resolve(latest)
  await fails(waiting, "authentication")
  await fails(coordinator.request(), "authentication")
  assert.deepEqual(changes, [null])
  counts(1, 1)
})

for (const [status, code, kind] of [
  [401, "AUTH_REFRESH_TOKEN_INVALID", "authentication"],
  [403, "SECURITY_ACCESS_DENIED", "forbidden"],
  [429, "AUTH_RATE_LIMIT_EXCEEDED", "rateLimit"],
  [500, "AUTH_REFRESH_TOKEN_OPERATION_FAILED", "http"],
  [503, "AUTH_REFRESH_TOKEN_UNAVAILABLE", "http"],
  [503, "AUTH_RATE_LIMIT_UNAVAILABLE", "http"],
]) {
  test(`Axios ${code} is shared, preserved and never retried`, async t => {
    const calls = stubFetch(t, () => Response.json({ code }, { status, headers: { "Retry-After": "31" } }))
    const { coordinator, changes, counts } = setup(t, { ...authApi, existing: user })
    const controller = new AbortController()
    const results = await Promise.allSettled([coordinator.request(controller.signal), coordinator.request()])
    const error = results[0].reason
    assert.ok(error instanceof ApiError)
    assert.equal(error, results[1].reason)
    assert.equal(error.status, status)
    assert.equal(error.code, code)
    assert.equal(error.kind, kind)
    assert.equal(error.retryAfterSeconds, status === 429 ? 31 : null)
    assert.equal(listeners(controller.signal), 0)
    assert.equal(store.getAccessToken(), null)
    assert.deepEqual(changes, [null])
    assert.equal(coordinator.active, false)
    await fails(coordinator.request(), "authentication")
    counts(1, 0)
    assert.deepEqual(calls, rotation)
  })
}

for (const kind of ["network", "timeout", "invalidResponse", "cancelled", "busy"]) {
  test(`a shared ${kind} failure blocks repeated automatic requests`, async t => {
    const failure = new ApiError(kind)
    const { coordinator, counts } = setup(t, { refresh() { throw failure } })
    const results = await Promise.allSettled([coordinator.request(), coordinator.request()])
    assert.ok(results.every(result => result.reason === failure))
    assert.equal(coordinator.blocked, true)
    await fails(coordinator.request(), "authentication")
    await fails(coordinator.request(), "authentication")
    counts(1, 0)
  })
}

test("failed Me after rotation preserves its error and blocks further refresh", async t => {
  const code = "AUTH_ACCESS_TOKEN_INVALID"
  const calls = stubFetch(t, () => Response.json(payload), () => Response.json({ code }, { status: 401 }))
  const { coordinator, changes, counts } = setup(t, { ...authApi, existing: user })
  await assert.rejects(coordinator.request(), { kind: "authentication", status: 401, code })
  await fails(coordinator.request(), "authentication")
  assert.equal(store.getAccessToken(), null)
  assert.deepEqual(changes, [null])
  counts(1, 1)
  assert.deepEqual(calls, [...rotation, confirmation])
})

test("pre-aborted waiter starts nothing", async t => {
  const { coordinator, counts } = setup(t)
  await fails(coordinator.request(AbortSignal.abort()), "cancelled")
  assert.equal(coordinator.blocked, false)
  counts(0, 0)
})

test("cancelling one waiter leaves the shared signal and the other waiter intact", async t => {
  const response = delayed()
  const { coordinator, counts } = setup(t, { refresh: response.respond })
  const first = new AbortController()
  const second = new AbortController()
  const cancelled = coordinator.request(first.signal)
  const remaining = coordinator.request(second.signal)
  const [signal] = await response.started
  assert.equal(listeners(first.signal), 1)
  first.abort()
  await fails(cancelled, "cancelled")
  assert.equal(signal.aborted, false)
  assert.equal(listeners(first.signal), 0)
  response.resolve(refreshedSession())
  assert.deepEqual((await remaining).user, latest)
  assert.equal(listeners(second.signal), 0)
  counts(1, 1)
})

for (const success of [true, false]) {
  test(`all waiters cancel before shared ${success ? "success" : "failure"}`, async t => {
    const response = delayed()
    const { coordinator, counts, changes } = setup(t, { refresh: response.respond })
    const callers = [new AbortController(), new AbortController()]
    const waiting = callers.map(caller => fails(coordinator.request(caller.signal), "cancelled"))
    const [signal] = await response.started
    callers.forEach(caller => caller.abort())
    await Promise.all(waiting)
    assert.equal(signal.aborted, false)
    assert.equal(coordinator.active, true)
    if (success) response.resolve(refreshedSession())
    else response.reject(new ApiError("network"))
    await coordinator.whenSettled()
    assert.equal(coordinator.active, false)
    assert.equal(coordinator.blocked, !success)
    assert.equal(changes.length, 1)
    assert.equal(changes[0] === null, !success)
    if (!success) await fails(coordinator.request(), "authentication")
    counts(1, success ? 1 : 0)
  })
}

test("invalidation before dispatch prevents a rotation", async t => {
  const { coordinator, counts } = setup(t)
  const waiting = coordinator.request()
  coordinator.invalidate(coordinator.generation)
  await fails(waiting, "cancelled")
  assert.equal(coordinator.blocked, true)
  counts(0, 0)
})

for (const success of [true, false]) {
  const outcome = success ? "success" : "failure"
  test(`invalidation keeps rotation pending until late ${outcome}`, async t => {
    const response = delayed()
    const { coordinator, changes, counts } = setup(t, { existing: user, refresh: response.respond })
    const original = coordinator.generation
    const waiting = coordinator.request()
    const [signal] = await response.started
    coordinator.invalidate(original)
    const drained = coordinator.whenSettled()
    assert.equal(signal.aborted, false)
    assert.equal(coordinator.active, true)
    assert.equal(store.getAccessToken(), null)
    await fails(coordinator.request(), "authentication")
    assert.throws(() => coordinator.commitVerifiedLogin(coordinator.generation, candidate(), other),
      { kind: "busy" })
    if (success) response.resolve(refreshedSession())
    else response.reject(new ApiError("timeout"))
    await fails(waiting, "cancelled")
    await drained
    assert.equal(coordinator.active, false)
    assert.deepEqual(changes, [null])
    await fails(coordinator.request(), "authentication")
    counts(1, 0)
  })

  test(`obsolete Me ${outcome} cannot change a new login or release its flight`, async t => {
    const oldMe = delayed()
    const newMe = delayed()
    const { coordinator, changes, counts } = setup(t, {
      existing: user,
      refresh: () => refreshedSession(changes.length ? other : user),
      getMe: (...args) => (changes.length ? newMe : oldMe).respond(...args),
    })
    const original = coordinator.generation
    const waiting = coordinator.request()
    const [, signal] = await oldMe.started
    coordinator.invalidate(original)
    assert.equal(signal.aborted, true)
    await fails(coordinator.request(), "authentication")
    const login = coordinator.commitVerifiedLogin(coordinator.generation, candidate("new.login.value"), other)
    const newer = store.getAccessToken()
    const current = coordinator.generation
    const next = coordinator.request()
    await newMe.started

    // Simulate a transport which ignores abort and completes after the new flight starts.
    if (success) oldMe.resolve(latest)
    else oldMe.reject(new ApiError("authentication", { status: 401 }))
    await fails(waiting, "cancelled")
    assert.equal(coordinator.generation, current)
    assert.equal(coordinator.active, true)
    assert.equal(coordinator.blocked, false)
    assert.ok(store.getAccessToken() === newer)
    assert.deepEqual(changes, [null, login])
    const joined = coordinator.request()
    newMe.resolve(other)
    assert.equal(await next, await joined)
    assert.equal(coordinator.active, false)
    counts(2, 2)
  })
}

test("only a current verified login releases the barrier", async t => {
  let first = true
  const { coordinator, counts } = setup(t, {
    refresh() {
      if (!first) return refreshedSession(other)
      first = false
      throw new ApiError("timeout")
    },
    getMe: () => other,
  })
  const old = coordinator.generation
  await fails(coordinator.request(), "timeout")
  const current = coordinator.generation
  assert.throws(() => coordinator.commitVerifiedLogin(old, candidate(), other), { kind: "cancelled" })
  assert.throws(() => coordinator.commitVerifiedLogin(current, candidate(), { ...other, status: "PENDING" }),
    { kind: "invalidResponse" })
  assert.throws(() => coordinator.commitVerifiedLogin(current, { ...candidate(), expiresAt: 1 }, other),
    { kind: "authentication" })
  await fails(coordinator.request(), "authentication")
  counts(1, 0)
  coordinator.commitVerifiedLogin(current, candidate("new.login.value"), other)
  assert.equal(coordinator.blocked, false)
  assert.notEqual(coordinator.generation, current)
  assert.throws(() => coordinator.invalidate(current), { kind: "cancelled" })
  await fails(coordinator.request(undefined, old), "cancelled")
  assert.ok(store.getAccessToken().accessToken === "new.login.value")
  assert.deepEqual((await coordinator.request()).user, other)
  counts(2, 1)
})

test("invalidation between commit and delivery prevents a stale success", async t => {
  const { coordinator, counts } = setup(t, {
    onChange(session) {
      if (session) queueMicrotask(() => coordinator.invalidate(coordinator.generation))
    },
  })
  await fails(coordinator.request(), "cancelled")
  assert.equal(store.getAccessToken(), null)
  assert.equal(coordinator.blocked, true)
  counts(1, 1)
})

test("cancellation at delivery affects only the individual waiter", async t => {
  const controller = new AbortController()
  const { coordinator, counts } = setup(t, {
    onChange: () => queueMicrotask(() => controller.abort()),
  })
  const waiting = coordinator.request(controller.signal)
  const otherWaiter = coordinator.request()
  await fails(waiting, "cancelled")
  assert.equal(listeners(controller.signal), 0)
  assert.deepEqual((await otherWaiter).user, latest)
  assert.equal(coordinator.blocked, false)
  counts(1, 1)
})
