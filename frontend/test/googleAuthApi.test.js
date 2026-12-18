import assert from "node:assert/strict"
import { registerHooks } from "node:module"
import { after, test } from "node:test"

const origin = "https://app.example.test"
const NativeRequest = globalThis.Request
globalThis.Request = class extends NativeRequest {
  constructor(url, options) {
    super(typeof url === "string" ? new URL(url, origin) : url, options)
  }
}
after(() => { globalThis.Request = NativeRequest })

// Exercise the original wire contract in isolation. Expose the private helpers
// only to this Node test module, without changing the application's exports.
const transportUrl = new URL("../src/features/auth/api/authApi.js?wire", import.meta.url)
const hooks = registerHooks({
  load(url, context, next) {
    const module = next(url, context)
    if (url !== transportUrl.href) return module
    return { ...module, source: module.source + "\nexport { postGoogleChallenge, postGoogleLogin }" }
  },
})
const {
  postGoogleChallenge: googleChallenge, postGoogleLogin: googleLogin,
} = await import(transportUrl.href)
hooks.deregister()
const store = await import("../src/features/auth/lib/accessToken.js")
const csrf = { headerName: "X-XSRF-TOKEN", parameterName: "_csrf", token: "test_csrf" }
const credential = "fixture.signed.value"
const challenge = { nonce: "a_".repeat(21) + "8", expiresIn: 17 }
const user = { userId: 1, email: "test@example.test", displayName: "Test", status: "ACTIVE" }
const login = {
  accessToken: "app.payload.signature", tokenType: "Bearer", expiresIn: 37,
  user, scope: "ACCOUNT", tenantId: null,
}
const now = 1800000000000

function transport(t) {
  const calls = []
  const replies = []
  t.mock.method(globalThis, "fetch", async request => {
    calls.push(request)
    const reply = replies.shift()
    if (!reply) throw new Error("Unexpected request")
    return typeof reply === "function" ? reply(request) : reply
  })
  t.after(() => {
    assert.equal(replies.length, 0)
    assert.equal(calls.length, expected.length)
    for (const [i, request] of calls.entries()) {
      const path = expected[i]
      const post = path !== "csrf"
      assert.equal(request.method, post ? "POST" : "GET")
      assert.ok(request.url === origin + "/api/auth/" + path)
      assert.equal(request.mode, "same-origin")
      assert.equal(request.credentials, "same-origin")
      assert.equal(request.redirect, "error")
      assert.ok(request.headers.get(csrf.headerName) === (post ? csrf.token : null))
      assert.equal(request.headers.has("Authorization"), false)
      assert.equal(request.headers.has("Cookie"), false)
      if (path !== "google/login") assert.ok(request.body === null)
    }
  })
  const expected = []
  function queue(path, response) {
    expected.push(path)
    replies.push(response)
  }
  function exchange(endpoint, response, get = Response.json(csrf)) {
    queue("csrf", get)
    queue("google/" + endpoint, response)
  }
  return { calls, queue, exchange }
}

function fails(promise, kind = "invalidResponse", details = {}) {
  return assert.rejects(promise, { name: "ApiError", kind, ...details })
}

test("challenge returns the actual TTL including boundaries, measured before CSRF", async t => {
  const { exchange } = transport(t)
  t.mock.timers.enable({ apis: ["Date"], now })
  for (const expiresIn of [1, 17, 300]) {
    const start = Date.now()
    exchange("challenge", Response.json({ ...challenge, expiresIn }), () => {
      t.mock.timers.tick(500)
      return Response.json(csrf)
    })
    const result = await googleChallenge()
    assert.ok(result.nonce === challenge.nonce)
    assert.equal(result.expiresIn, expiresIn)
    assert.equal(result.expiresAt, start + expiresIn * 1000)
  }
})

test("challenge requires a canonical nonce and whole seconds within the server range", async t => {
  const { exchange } = transport(t)
  for (const changes of [
    ...[undefined, "", 1, "a".repeat(42), "a".repeat(43), "+" + challenge.nonce.slice(1),
      challenge.nonce + "="].map(nonce => ({ nonce })),
    ...[undefined, "1", 0, -1, 1.5, 301, 2 ** 53].map(expiresIn => ({ expiresIn })),
  ]) {
    exchange("challenge", Response.json({ ...challenge, ...changes }))
    await fails(googleChallenge())
  }
})

test("challenge rejects an unsafe deadline", async t => {
  const { exchange } = transport(t)
  t.mock.method(Date, "now", () => Number.MAX_SAFE_INTEGER)
  exchange("challenge", Response.json(challenge))
  await fails(googleChallenge())
})

test("login preserves the credential and returns an uncommitted application candidate", async t => {
  const { exchange, calls } = transport(t)
  t.mock.timers.enable({ apis: ["Date"], now })
  store.setAccessToken(store.createAccessToken({ ...login, accessToken: "old.test.value" }, now))
  t.after(store.clearAccessToken)
  const previous = store.getAccessToken()
  const maximum = "a.b." + "-_".repeat(4094)
  exchange("login", Response.json(login), () => {
    t.mock.timers.tick(800)
    return Response.json(csrf)
  })
  const { candidate, user: profile, context } = await googleLogin({ credential: maximum, extra: true })
  assert.ok(await calls[1].text() === JSON.stringify({ credential: maximum }))
  assert.deepEqual(profile, user)
  assert.deepEqual(context, { scope: "ACCOUNT", tenantId: null })
  assert.ok(candidate.accessToken === login.accessToken)
  assert.equal(candidate.expiresAt, now + 37000)
  assert.equal(candidate.expiresIn, 37)
  assert.equal(candidate.tokenType, "Bearer")
  assert.ok(Object.isFrozen(candidate))
  assert.ok(store.getAccessToken() === previous)
})

test("login rejects malformed credentials before CSRF", async t => {
  transport(t)
  for (const input of [
    undefined, null, {}, ...[undefined, null, "", " ", 3, "a.b." + "x".repeat(8189),
      "a.b.c ", "a.b\nc.d", "a.b.\0", "a..b", "a.b", "a.b.c=", "a.b.c.d"].map(credential => ({ credential })),
  ]) await fails(googleLogin(input), "validation")
})

test("login enforces the common candidate and ACTIVE identity contract and rejects credential echoes", async t => {
  const { exchange } = transport(t)
  for (const changes of [
    { accessToken: undefined }, { accessToken: "bad.token" }, { accessToken: credential },
    { tokenType: "bearer" }, { expiresIn: 0 }, { expiresIn: 2 ** 53 }, { user: undefined },
    ...[{ userId: 0 }, { userId: 1.5 }, { email: undefined }, { displayName: undefined },
      { status: "PENDING" }, { status: "INACTIVE" }].map(fields => ({ user: { ...user, ...fields } })),
  ]) {
    exchange("login", Response.json({ ...login, ...changes }))
    await fails(googleLogin({ credential }))
  }
  assert.equal(store.getAccessToken(), null)
})

const common = [
  [403, "SECURITY_ACCESS_DENIED", "forbidden"],
  [429, "AUTH_RATE_LIMIT_EXCEEDED", "rateLimit"],
  [503, "AUTH_RATE_LIMIT_UNAVAILABLE"],
  [503, "AUTH_GOOGLE_AUTH_DISABLED"],
  [503, "AUTH_GOOGLE_AUTH_UNAVAILABLE"],
  [500, "AUTH_GOOGLE_AUTH_OPERATION_FAILED"],
  [500, "COMMON_INTERNAL_SERVER_ERROR"],
  [502, null],
]
const loginErrors = [
  [400, "COMMON_VALIDATION_FAILED", "validation"],
  [400, "COMMON_MALFORMED_JSON"],
  [401, "AUTH_GOOGLE_CHALLENGE_INVALID", "authentication"],
  [401, "AUTH_GOOGLE_ID_TOKEN_INVALID", "authentication"],
  [401, "AUTH_GOOGLE_LOGIN_FAILED", "authentication"],
  [409, "AUTH_EMAIL_ALREADY_EXISTS"],
  [409, "AUTH_GOOGLE_ACCOUNT_CONFLICT"],
  [503, "AUTH_REFRESH_TOKEN_UNAVAILABLE"],
  [500, "AUTH_REFRESH_TOKEN_OPERATION_FAILED"],
]

for (const [path, invoke, result, errors] of [
  ["challenge", googleChallenge, challenge, common],
  ["login", (signal, hook) => googleLogin({ credential }, signal, hook), login, [...common, ...loginErrors]],
]) {
  test(path + " requires HTTP 200, valid JSON and remaining lifetime", async t => {
    const { exchange } = transport(t)
    t.mock.timers.enable({ apis: ["Date"], now })
    for (const reply of [
      new Response("{"), new Response(null), Response.json(result, { status: 201 }),
      () => {
        t.mock.timers.tick(result.expiresIn * 1000)
        return Response.json(result)
      },
    ]) {
      exchange(path, reply)
      await fails(invoke())
    }
  })

  test(path + " preserves only normalized HTTP error metadata with no replay", async t => {
    const { exchange } = transport(t)
    for (const [status, code, kind = "http"] of errors) {
      exchange(path, Response.json({
        code, detail: credential, errors: [{ field: "credential", message: credential }],
      }, { status, headers: { "Retry-After": "23" } }))
      await assert.rejects(invoke(), error => {
        assert.equal(error.name, "ApiError")
        assert.equal(error.kind, kind)
        assert.equal(error.status, status)
        assert.equal(error.code, code)
        assert.equal(error.retryAfterSeconds, status === 429 ? 23 : null)
        assert.deepEqual(error.fieldErrors, kind === "validation" ? [{ field: "credential" }] : [])
        assert.ok(!("response" in error || "request" in error || "config" in error))
        assert.ok(!(String(error) + JSON.stringify(error)).includes(credential))
        return true
      })
    }
  })

  test(path + " distinguishes lost responses and the ten second timeout without retries", async t => {
    const { exchange } = transport(t)
    t.mock.timers.enable({ apis: ["setTimeout"] })
    exchange(path, () => { throw new TypeError("Failed to fetch") })
    await fails(invoke(), "network", { status: null })
    exchange(path, request => new Promise((resolve, reject) => {
      request.signal.addEventListener("abort", () => reject(request.signal.reason), { once: true })
      t.mock.timers.tick(10000)
    }))
    await fails(invoke(), "timeout", { status: null })
  })

  test(path + " cannot dispatch after cancellation or failed CSRF validation", async t => {
    const { queue } = transport(t)
    const hook = t.mock.fn()
    await fails(invoke(AbortSignal.abort(), hook), "cancelled")
    queue("csrf", Response.json({ ...csrf, token: "" }))
    await fails(invoke(undefined, hook))
    queue("csrf", Response.json({ code: "SECURITY_ACCESS_DENIED" }, { status: 403 }))
    await fails(invoke(undefined, hook), "forbidden")
    const controller = new AbortController()
    queue("csrf", () => {
      controller.abort()
      return Response.json(csrf)
    })
    await fails(invoke(controller.signal, hook), "cancelled")
    assert.equal(hook.mock.callCount(), 0)
  })

  test(path + " runs the exclusive ownership check once between CSRF and dispatch", async t => {
    const { queue, exchange, calls } = transport(t)
    queue("csrf", Response.json(csrf))
    await fails(invoke(undefined, () => { throw new Error(credential) }), "unknown",
      { message: "API request failed (unknown)" })
    const controller = new AbortController()
    queue("csrf", Response.json(csrf))
    await fails(invoke(controller.signal, () => controller.abort()), "cancelled")
    const order = []
    exchange(path, () => {
      order.push("post")
      return Response.json(result)
    })
    const pending = invoke(undefined, () => order.push(calls.length))
    await fails(googleChallenge(), "busy")
    await pending
    assert.deepEqual(order, [3, "post"])
  })

  test(path + " rejects cancellation during final expiration validation", async t => {
    const { exchange } = transport(t)
    const controller = new AbortController()
    exchange(path, () => {
      const received = Date.now()
      t.mock.method(Date, "now", () => {
        controller.abort()
        return received
      })
      return Response.json(result)
    })
    await fails(invoke(controller.signal), "cancelled")
  })
}
