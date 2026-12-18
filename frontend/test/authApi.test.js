import assert from "node:assert/strict"
import { after, test } from "node:test"
import ja from "../src/i18n/locales/ja/errors.json" with { type: "json" }
import ko from "../src/i18n/locales/ko/errors.json" with { type: "json" }
import { getApiErrorKey } from "../src/api/errorMessages.js"

// Supply the document base missing in Node before Axios detects Fetch support.
const origin = "https://app.example.test"
const NativeRequest = globalThis.Request
globalThis.Request = class extends NativeRequest {
  constructor(url, options) {
    super(typeof url === "string" ? new URL(url, origin) : url, options)
  }
}
after(() => { globalThis.Request = NativeRequest })

const auth = await import("../src/features/auth/api/authApi.js")
const store = await import("../src/features/auth/lib/accessToken.js")
const { default: api } = await import("../src/api/client.js")
const { ApiError } = await import("../src/api/errors.js")
const { queryClient } = await import("../src/app/providers/queryClient.js")

const csrf = { headerName: "X-XSRF-TOKEN", parameterName: "_csrf", token: "test_csrf-1==" }
const user = { userId: 1, email: "test@example.test", displayName: "Test User", status: "ACTIVE" }
const context = { scope: "ACCOUNT", tenantId: null }
const result = { accessToken: "test.payload.signature", tokenType: "Bearer", expiresIn: 37, user, ...context }
const credentials = { email: user.email, password: "test-only" }
const pending = { ...user, status: "PENDING", verificationDeliveryStatus: "SENT" }
const now = 1800000000000

function exchange(t, ...steps) {
  const requests = []
  t.mock.method(globalThis, "fetch", async request => {
    const reply = steps[requests.length]?.[1]
    requests.push(request)
    if (!reply) throw new Error("Unexpected request")
    return typeof reply === "function" ? reply(request) : reply
  })
  t.after(() => {
    assert.equal(requests.length, steps.length)
    for (const [index, request] of requests.entries()) {
      const [method, path] = steps[index][0].split(" ")
      assert.equal(request.method, method)
      assert.ok(request.url === origin + "/api/auth/" + path)
      assert.equal(request.mode, "same-origin")
      assert.equal(request.credentials, "same-origin")
      assert.equal(request.redirect, "error")
      assert.ok(request.headers.get(csrf.headerName) === (method === "POST" ? csrf.token : null))
      assert.equal(request.headers.has("Authorization"), path === "me")
      assert.equal(request.headers.has("Cookie"), false)
      assert.equal(request.headers.has("X-Refresh-Token"), false)
      if (method === "GET" || path === "refresh") assert.ok(request.body === null)
    }
  })
  return requests
}

function csrfStep() {
  return ["GET csrf", Response.json(csrf)]
}

function refreshExchange(t, reply) {
  return exchange(t, csrfStep(), ["POST refresh", reply])
}

function fails(promise, kind, details = {}) {
  return assert.rejects(promise, { name: "ApiError", kind, ...details })
}

test("refresh returns only a candidate and user, preserving the existing session", async t => {
  t.mock.timers.enable({ apis: ["Date"], now })
  store.setAccessToken(store.createAccessToken({ ...result, accessToken: "old.test.value" }, now))
  t.after(store.clearAccessToken)
  const previous = store.getAccessToken()
  const { accessToken, tokenType, expiresIn } = result
  refreshExchange(t, () => {
    t.mock.timers.tick(1200)
    return Response.json({ ...result, extra: true, user: { ...user, extra: true } })
  })
  const value = await auth.refresh(new AbortController().signal)
  assert.deepEqual(value, { candidate: { accessToken, tokenType, expiresIn, expiresAt: now + 37000 }, user, context })
  assert.ok(store.getAccessToken() === previous)
  assert.equal(queryClient.getQueryCache().getAll().length, 0)
  assert.equal(queryClient.getMutationCache().getAll().length, 0)
})

for (const [name, changes] of [
  ["missing token", { accessToken: undefined }],
  ["empty token", { accessToken: "" }],
  ["invalid wire format", { accessToken: "bad.token" }],
  ["oversized token", { accessToken: "a.b." + "c".repeat(4093) }],
  ["wrong token type", { tokenType: "bearer" }],
  ["missing user", { user: undefined }],
  ["missing scope", { scope: undefined }],
  ["missing account tenantId", { tenantId: undefined }],
  ["account with tenantId", { tenantId: "101" }],
  ["tenant with numeric tenantId", { scope: "TENANT", tenantId: 101 }],
  ["tenant with out-of-range tenantId", { scope: "TENANT", tenantId: "9223372036854775808" }],
  ...[undefined, 0, -1, 1.5, "37", 2 ** 53, Number.MAX_SAFE_INTEGER,
    Math.floor(Number.MAX_SAFE_INTEGER / 1000)].map(expiresIn => [
    `expiresIn ${expiresIn} (${typeof expiresIn})`, { expiresIn },
  ]),
  ...Object.entries({
    userId: [undefined, 0, -1, 1.2, "1", 2 ** 53],
    email: [undefined, ""],
    displayName: [undefined, ""],
    status: [undefined, "PENDING", "SUSPENDED"],
  }).flatMap(([field, values]) => values.map(value => [
    `user.${field} ${value}`, { user: { ...user, [field]: value } },
  ])),
]) {
  test(`refresh rejects ${name}`, async t => {
    refreshExchange(t, Response.json({ ...result, ...changes }))
    await fails(auth.refresh(), "invalidResponse")
  })
}

for (const [name, response] of [
  ["malformed JSON", new Response("{")],
  ["unexpected 201", Response.json(result, { status: 201 })],
  ["empty 204", new Response(null, { status: 204 })],
]) {
  test(`refresh rejects ${name}`, async t => {
    refreshExchange(t, response)
    await fails(auth.refresh(), "invalidResponse")
  })
}

test("refresh rejects a candidate expired on arrival", async t => {
  t.mock.timers.enable({ apis: ["Date"], now })
  refreshExchange(t, () => {
    t.mock.timers.tick(37000)
    return Response.json(result)
  })
  await fails(auth.refresh(), "invalidResponse")
})

for (const [status, code, kind, key] of [
  [401, "AUTH_REFRESH_TOKEN_INVALID", "authentication", "auth.refreshTokenInvalid"],
  [403, "SECURITY_ACCESS_DENIED", "forbidden", "security.accessDenied"],
  [429, "AUTH_RATE_LIMIT_EXCEEDED", "rateLimit", "auth.rateLimitExceeded"],
  [503, "AUTH_RATE_LIMIT_UNAVAILABLE", "http", "auth.rateLimitUnavailable"],
  [503, "AUTH_REFRESH_TOKEN_UNAVAILABLE", "http", "auth.refreshTokenUnavailable"],
  [500, "AUTH_REFRESH_TOKEN_OPERATION_FAILED", "http", "auth.refreshTokenOperationFailed"],
  [418, "UNKNOWN_CODE", "http", "common.requestFailed"],
]) {
  test(`refresh preserves and localizes ${code} without retry`, async t => {
    const headers = { "Retry-After": "45" }
    refreshExchange(t, Response.json({ code, detail: "private" }, { status, headers }))
    await assert.rejects(auth.refresh(), error => {
      assert.ok(error instanceof ApiError)
      assert.equal(error.kind, kind)
      assert.equal(error.status, status)
      assert.equal(error.code, code)
      assert.equal(error.retryAfterSeconds, status === 429 ? 45 : null)
      assert.equal(getApiErrorKey(error), "errors." + key)
      for (const locale of [ja, ko]) assert.ok(key.split(".").reduce((obj, k) => obj[k], locale))
      assert.ok(!JSON.stringify(error).includes("private"))
      return true
    })
  })
}

for (const delay of ["0", "-1", "1.5", "invalid", "9007199254740992"]) {
  test(`refresh ignores invalid Retry-After ${delay}`, async t => {
    refreshExchange(t, new Response(null, { status: 429, headers: { "Retry-After": delay } }))
    await fails(auth.refresh(), "rateLimit", { retryAfterSeconds: null })
  })
}

function offline() {
  throw new TypeError("Failed to fetch")
}

test("network failure does not retry and releases the lock", async t => {
  exchange(t, csrfStep(), ["POST refresh", offline], csrfStep())
  await fails(auth.refresh(), "network")
  assert.deepEqual(await auth.getCsrfToken(), csrf)
})

function waitForAbort(request) {
  return new Promise((resolve, reject) => {
    request.signal.addEventListener("abort", () => reject(request.signal.reason), { once: true })
  })
}

test("Axios timeout does not retry", async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] })
  refreshExchange(t, request => {
    const pending = waitForAbort(request)
    t.mock.timers.tick(10000)
    return pending
  })
  await fails(auth.refresh(), "timeout")
})

for (const [name, reply, kind = "invalidResponse"] of [
  ["network failure", offline, "network"],
  ["HTTP failure", new Response(null, { status: 403 }), "forbidden"],
  ["wrong status", Response.json(csrf, { status: 201 })],
  ["wrong header", Response.json({ ...csrf, headerName: "Authorization" })],
  ["wrong parameter", Response.json({ ...csrf, parameterName: "other" })],
  ["missing token", Response.json({ ...csrf, token: undefined })],
  ["invalid token", Response.json({ ...csrf, token: "bad token" })],
]) {
  test(`CSRF ${name} prevents refresh`, async t => {
    exchange(t, ["GET csrf", reply])
    await fails(auth.refresh(), kind)
  })
}

test("refresh rejects overlapping refresh and login until completion", async t => {
  const started = Promise.withResolvers()
  const response = Promise.withResolvers()
  exchange(t, csrfStep(), ["POST refresh", () => {
    started.resolve()
    return response.promise
  }], csrfStep())
  const first = auth.refresh()
  await started.promise
  await fails(auth.refresh(), "busy")
  await fails(auth.login(credentials), "busy")
  response.resolve(Response.json(result))
  await first
  await auth.getCsrfToken()
})

test("pre-aborted refresh sends nothing", async t => {
  exchange(t)
  await fails(auth.refresh(AbortSignal.abort()), "cancelled")
})

for (const phase of ["csrf", "refresh"]) {
  test(`abort during ${phase} reaches Fetch and releases the lock`, async t => {
    const controller = new AbortController()
    const abort = request => {
      const pending = waitForAbort(request)
      controller.abort()
      return pending
    }
    const steps = phase === "csrf" ? [["GET csrf", abort]] : [csrfStep(), ["POST refresh", abort]]
    exchange(t, ...steps, csrfStep())
    await fails(auth.refresh(controller.signal), "cancelled")
    await auth.getCsrfToken()
  })
}

test("abort after CSRF before refresh dispatch", async t => {
  const controller = new AbortController()
  exchange(t, csrfStep())
  const id = api.interceptors.request.use(config => {
    if (config.url === "/auth/refresh") controller.abort()
    return config
  })
  t.after(() => api.interceptors.request.eject(id))
  await fails(auth.refresh(controller.signal), "cancelled")
  assert.ok(controller.signal.aborted)
})

test("abort during candidate expiry check prevents success", async t => {
  const controller = new AbortController()
  refreshExchange(t, () => {
    const receivedAt = Date.now()
    t.mock.method(Date, "now", () => {
      controller.abort()
      return receivedAt
    })
    return Response.json(result)
  })
  await fails(auth.refresh(controller.signal), "cancelled")
})

const verified = {
  userId: user.userId, email: user.email, status: user.status, emailVerifiedAt: "2026-12-15T12:00:00",
}
const resent = { ...pending }
delete resent.displayName

for (const [method, path, body, data, status] of [
  ["signup", "signup", { ...credentials, displayName: user.displayName }, pending, 201],
  ["verifyEmail", "verify-email", { ...credentials, code: "012345" }, verified, 200],
  ["resendVerificationCode", "resend-verification-code", credentials, resent, 200],
  ["login", "login", credentials, result, 200],
]) {
  test(`${method} keeps its body and response contract`, async t => {
    const requests = exchange(t, csrfStep(), ["POST " + path, Response.json(data, { status })])
    const value = await auth[method]({ ...body, extra: true })
    assert.deepEqual(await requests[1].json(), body)
    if (method === "login") {
      assert.deepEqual(value.user, user)
      assert.ok(value.candidate.accessToken === result.accessToken)
      assert.equal(store.getAccessToken(), null)
    } else {
      assert.deepEqual(value, data)
    }
  })

  test(`${method} rejects invalid credentials before CSRF`, async t => {
    exchange(t)
    await fails(auth[method]({ ...body, password: 42 }), "validation")
  })
}

test("login rejects an inactive user", async t => {
  exchange(t, csrfStep(), ["POST login", Response.json({ ...result, user: pending })])
  await fails(auth.login(credentials), "invalidResponse")
})

test("only Me receives the candidate as Bearer and requires ACTIVE", async t => {
  const requests = exchange(t, ["GET me", Response.json(user)], ["GET me", Response.json(pending)])
  const candidate = store.createAccessToken(result, Date.now())
  assert.deepEqual(await auth.getMe(candidate), user)
  assert.ok(requests[0].headers.get("Authorization") === "Bearer " + result.accessToken)
  await fails(auth.getMe(candidate), "invalidResponse")
})

test("client rejects external endpoints, redirects and authorization overrides", async t => {
  exchange(t)
  await fails(api.post("https://external.example.test/auth/refresh"), "unknown")
  await fails(api.post("/auth/refresh", undefined, { fetchOptions: { redirect: "follow" } }), "unknown")
  await fails(api.post("/auth/refresh", undefined, { headers: { Authorization: "test" } }), "unknown")
})

test("logout checks ownership after CSRF and sends exactly one bodyless POST", async t => {
  const order = []
  const requests = exchange(t, ["GET csrf", () => {
    order.push("csrf")
    return Response.json(csrf)
  }], ["POST logout", () => {
    order.push("logout")
    return new Response(null, { status: 204, headers: { "Cache-Control": "no-store" } })
  }])
  assert.equal(await auth.logout(undefined, () => order.push("check")), undefined)
  assert.deepEqual(order, ["csrf", "check", "logout"])
  assert.equal(requests[1].body, null)
  assert.equal(store.getAccessToken(), null)
})

for (const status of [200, 201, 202, 205]) {
  test(`logout rejects empty HTTP ${status} without retry`, async t => {
    exchange(t, csrfStep(), ["POST logout", new Response(null, { status })])
    await fails(auth.logout(), "invalidResponse")
  })
}

test("logout rejects unexpected data observable on a 204 response", async t => {
  // Native Response forbids a 204 body. Simulate an invalid adapter result.
  const id = api.interceptors.response.use(response => {
    if (response.status === 204) response.data = {}
    return response
  })
  t.after(() => api.interceptors.response.eject(id))
  exchange(t, csrfStep(), ["POST logout", new Response(null, { status: 204 })])
  await fails(auth.logout(), "invalidResponse")
})

for (const [status, code, kind, key] of [
  [403, "SECURITY_ACCESS_DENIED", "forbidden", "security.accessDenied"],
  [429, "AUTH_RATE_LIMIT_EXCEEDED", "rateLimit", "auth.rateLimitExceeded"],
  [503, "AUTH_RATE_LIMIT_UNAVAILABLE", "http", "auth.rateLimitUnavailable"],
  [503, "AUTH_REFRESH_TOKEN_UNAVAILABLE", "http", "auth.refreshTokenUnavailable"],
  [500, "AUTH_REFRESH_TOKEN_OPERATION_FAILED", "http", "auth.refreshTokenOperationFailed"],
  [500, "AUTH_LOGOUT_OPERATION_FAILED", "http", "auth.logoutOperationFailed"],
  [500, "COMMON_INTERNAL_SERVER_ERROR", "http", "common.internalServerError"],
]) {
  test(`logout normalizes and localizes ${code} without retry`, async t => {
    exchange(t, csrfStep(), ["POST logout", Response.json({ code, detail: "private" }, {
      status, headers: { "Retry-After": "19", "X-Private": "private" },
    })])
    await assert.rejects(auth.logout(), error => {
      assert.ok(error instanceof ApiError)
      assert.equal(error.kind, kind)
      assert.equal(error.status, status)
      assert.equal(error.code, code)
      assert.equal(error.retryAfterSeconds, status === 429 ? 19 : null)
      assert.equal(getApiErrorKey(error), "errors." + key)
      for (const locale of [ja, ko]) assert.ok(key.split(".").reduce((obj, k) => obj[k], locale))
      assert.ok(!error.config && !error.response && !error.request && !JSON.stringify(error).includes("private"))
      return true
    })
  })
}

test("logout does not enter the POST path if CSRF is invalid or unavailable", async t => {
  exchange(t, ["GET csrf", Response.json({ ...csrf, token: "" })], ["GET csrf", offline])
  const check = t.mock.fn()
  await fails(auth.logout(undefined, check), "invalidResponse")
  await fails(auth.logout(undefined, check), "network")
  assert.equal(check.mock.callCount(), 0)
})

test("logout respects cancellation and normalizes a throwing ownership check", async t => {
  exchange(t, csrfStep(), csrfStep())
  await fails(auth.logout(AbortSignal.abort()), "cancelled")
  const controller = new AbortController()
  await fails(auth.logout(controller.signal, () => controller.abort()), "cancelled")
  await fails(auth.logout(undefined, () => { throw new Error("private") }), "unknown")
})

test("lost logout response is never retried", async t => {
  exchange(t, csrfStep(), ["POST logout", offline])
  await fails(auth.logout(), "network")
})

test("logout timeout is never retried", async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] })
  exchange(t, csrfStep(), ["POST logout", request => {
    const pending = waitForAbort(request)
    t.mock.timers.tick(10000)
    return pending
  }])
  await fails(auth.logout(), "timeout")
})
