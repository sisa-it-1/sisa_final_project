import assert from "node:assert/strict"
import { test } from "node:test"
import { QueryClient } from "@tanstack/react-query"
import {
  createAuthOwner, credentials, now, origin, pause, record, rotation, setup, tokens, user,
} from "./authOwnerFixture.js"
import { queryClient } from "../src/app/providers/queryClient.js"
import { ApiError } from "../src/api/errors.js"

// Synthetic business endpoints are served by the auth owner fixture.
const path = "/fixtures/items-1"
const safe = { replay: true }
const invalid = "AUTH_ACCESS_TOKEN_INVALID"
const failure = (status = 401, code = invalid) => Response.json({ code, status }, { status })
const ok = () => Response.json({ value: 1 })
const rotated = (accessToken = "new.access.value", identity = user) => Response.json({
  accessToken, tokenType: "Bearer", expiresIn: 120, user: identity,
  scope: "ACCOUNT", tenantId: null,
})
const bearer = request => request.headers.get("Authorization")

async function ready(t) {
  const env = setup(t, record, new QueryClient({ defaultOptions: queryClient.getDefaultOptions() }))
  env.owner = env.open()
  await env.owner.initialize()
  assert.deepEqual(env.calls, rotation)
  env.calls.length = env.locks.length = 0
  env.api = env.owner.protectedApi
  env.requests = []
  env.business = request => {
    env.requests.push(request)
    return env.reply(request)
  }
  env.reply = ok
  env.replies.refresh = () => rotated()
  return env
}

function pendingFetch(request) {
  return new Promise((resolve, reject) => {
    request.signal.addEventListener("abort", () => reject(request.signal.reason), { once: true })
  })
}

test("GET returns only JSON data and applies the fixed transport policy", async t => {
  const env = await ready(t)
  const params = { page: 2, active: true, q: "a & 한글" }
  assert.deepEqual(await env.api.get(path, { params }), { value: 1 })
  const [request] = env.requests
  assert.equal(request.url, origin + "/api" + path + "?page=2&active=true&q=a+%26+%ED%95%9C%EA%B8%80")
  assert.equal(bearer(request), "Bearer test.access.value")
  assert.equal(request.headers.has("X-XSRF-TOKEN"), false)
  assert.equal(request.credentials, "same-origin")
  assert.equal(request.mode, "same-origin")
  assert.equal(request.redirect, "error")
  assert.deepEqual(Object.keys(env.api), ["get", "post", "put", "patch", "delete"])
  assert.deepEqual(env.calls, ["GET"])
})

for (const method of ["post", "put", "patch", "delete"]) {
  test(method + " uses one exclusive CSRF operation, both headers and supports 204", async t => {
    const env = await ready(t)
    const before = env.raw
    env.reply = () => new Response(null, { status: 204 })
    const body = { data: [true, 2, null, { title: "Test" }] }
    const pending = method === "delete" ? env.api.delete(path) : env.api[method](path, body)
    const expected = JSON.stringify(body)
    body.data.length = 0
    assert.equal(await pending, null)
    const [request] = env.requests
    assert.equal(bearer(request), "Bearer test.access.value")
    assert.equal(request.headers.get("X-XSRF-TOKEN"), "test")
    assert.equal(request.redirect, "error")
    assert.equal(request.credentials, "same-origin")
    if (method !== "delete") assert.equal(request.headers.get("Content-Type"), "application/json")
    assert.equal(await request.text(), method === "delete" ? "" : expected)
    assert.deepEqual(env.calls, ["csrf", method.toUpperCase()])
    assert.equal(env.locks.length, 1)
    assert.equal(env.raw, before)
  })
}

for (const version of [0, 7]) {
  test(`DELETE snapshots and sends version=${version} through the bodyless CSRF transport`, async t => {
    const env = await ready(t)
    const csrf = pause()
    env.replies.csrf = csrf.wait
    env.reply = () => new Response(null, { status: 204 })
    const params = { version, active: false, q: "a & 한글" }
    const pending = env.api.delete(path, { params, signal: new AbortController().signal })
    params.version = 99
    params.extra = "late"
    await csrf.started
    assert.deepEqual(env.calls, ["csrf"])
    csrf.release()
    assert.equal(await pending, null)
    assert.deepEqual(env.calls, ["csrf", "DELETE"])
    assert.equal(env.locks.length, 1)
    const [request] = env.requests
    assert.equal(request.url, origin + "/api" + path + `?version=${version}&active=false&q=a+%26+%ED%95%9C%EA%B8%80`)
    assert.equal(request.method, "DELETE")
    assert.equal(request.body, null)
    assert.equal(bearer(request), "Bearer test.access.value")
    assert.equal(request.headers.get("X-XSRF-TOKEN"), "test")
  })
}

test("ambiguous URLs, public routes and all auth paths are excluded before CSRF or dispatch", async t => {
  const env = await ready(t)
  for (const url of ["https://example.test", origin + path, "//host", "items", "/", "/a/", "/a//b",
    "/api", "/API/api", "/health", "/ACTUATOR/health", "/public/x", "/auth/me", "/AUTH/login",
    "/auth/refresh", "/auth/csrf", "/auth/logout", "/%61uth/me", "/AuTh%2fme", "/auth;v/login",
    "/./b", "/a/../b", "/a/%2E%2e/b", "/a%5cb", "/a%252fb", "/a%255Cb", "/a\\b", "/a?b",
    "/a#b", "/a b", "/x\n", "/a\u0000b", "/a%00b", "/a%23b", null, new URL(origin)]) {
    await assert.rejects(env.api.get(url, safe), { kind: "validation" })
    await assert.rejects(env.api.post(url, {}), { dispatched: false })
    await assert.rejects(env.api.delete(url, { params: { version: 0 } }), { kind: "validation", dispatched: false })
  }
  assert.deepEqual(env.calls, [])
})

test("no Axios configuration, extra arguments or caller credentials enter the private transport", async t => {
  const env = await ready(t)
  for (const key of ["headers", "Authorization", "X-XSRF-TOKEN", "Cookie", "adapter", "auth", "bearer",
    "fetch", "env", "transformRequest", "transformResponse", "paramsSerializer", "baseURL", "url",
    "method", "withCredentials", "credentials", "redirect", "fetchOptions", "timeout", "validateStatus",
    "csrf", "withXSRFToken", Symbol("hidden")]) {
    const options = { [key]: { Authorization: "fixture" } }
    await assert.rejects(env.api.get(path, options), { kind: "validation" })
    await assert.rejects(env.api.put(path, {}, options), { dispatched: false })
    await assert.rejects(env.api.delete(path, options), { kind: "validation", dispatched: false })
  }
  await assert.rejects(env.api.get(path, {}, {}))
  const params = { version: 0 }
  for (const options of [{ ...safe, params }, { replay: false, params }, { data: {}, params }]) {
    await assert.rejects(env.api.delete(path, options), { kind: "validation", dispatched: false })
  }
  for (const method of ["post", "put", "patch"]) {
    await assert.rejects(env.api[method](path, {}, { params }), { kind: "validation", dispatched: false })
  }
  await assert.rejects(env.api.patch(path, {}, safe))
  await assert.rejects(env.api.get(path, { replay: 1 }))
  await assert.rejects(env.api.get(path, { signal: {} }))
  assert.deepEqual(env.calls, [])
})

test("query and body validation reject unsupported formats without invoking conversion hooks", async t => {
  const env = await ready(t)
  let invoked = false
  const getter = { get field() { invoked = true; return "unexpected" } }
  const custom = { toJSON() { invoked = true } }
  const conversion = { [Symbol.toPrimitive]() { invoked = true; return 1 } }
  const cycle = {}
  cycle.self = cycle
  for (const params of [getter, [], new URLSearchParams(), { q: {} }, { q: [] }, { q: null },
    { q: "a.b.c" }, { q: "Bearer secret" }, { q: "\n" }, { access_token: "x" }, { csrf: "x" },
    { "X-XSRF-TOKEN": "x" }, { password: "x" }, { Authorization: "x" }, custom,
    { q: conversion }, { q: { toString() { invoked = true; return "unexpected" } } }]) {
    await assert.rejects(env.api.get(path, { params, replay: true }), { kind: "validation" })
    await assert.rejects(env.api.delete(path, { params }), { kind: "validation", dispatched: false })
  }
  for (const body of [getter, custom, cycle, undefined, null, "raw", new FormData(), new Blob(),
    new ReadableStream(), new Date(), new Array(3), { n: NaN }, { b: 1n }, { fn() {} }]) {
    await assert.rejects(env.api.post(path, body), { kind: "validation", dispatched: false })
  }
  assert.equal(invoked, false)
  assert.deepEqual(env.calls, [])
  assert.deepEqual(env.locks, [])
})

test("validation errors expose field names only and never raw request or response objects", async t => {
  const env = await ready(t)
  env.reply = () => Response.json({
    code: "COMMON_VALIDATION_FAILED", detail: "secret", errors: [{ field: "name", message: "secret" }],
  }, { status: 400 })
  await assert.rejects(env.api.post(path, { data: "sensitive" }), error => {
    assert.ok(error instanceof ApiError)
    assert.equal(error.kind, "validation")
    assert.equal(error.dispatched, true)
    assert.deepEqual(error.fieldErrors, [{ field: "name" }])
    assert.doesNotMatch(JSON.stringify(error), /secret|sensitive|Bearer|X-XSRF|config|request|response/i)
    return true
  })
})

for (const state of ["anonymous", "initializing", "authenticating", "uncertain", "unsupported", "origin", "disabled", "disposed"]) {
  test(state + " cannot start cookie restoration or send protected requests", async t => {
    const env = setup(t, state === "uncertain" ? { ...record, state } : null)
    if (state === "unsupported") env.browser.navigator = {}
    const owner = env.open({ origin: state === "origin" ? origin + "0" : state === "disabled" ? null : origin })
    if (state !== "initializing") await owner.initialize()
    if (state === "disposed") await owner.dispose()
    const gate = pause()
    env.beforeGrant = gate.wait
    const login = state === "authenticating" ? owner.actions.signIn({ email: user.email, password: "fixture" }) : null
    const kind = state === "disposed" ? "cancelled" : "authentication"
    await assert.rejects(owner.protectedApi.get(path, safe), { kind })
    await assert.rejects(owner.protectedApi.delete(path), { kind, dispatched: false })
    assert.deepEqual(env.calls, [])
    gate.release()
    await login
    if (state === "uncertain") assert.equal(env.read().state, "uncertain")
  })
}

test("missed cross-tab login is reconciled before a request starts", async t => {
  const env = await ready(t)
  env.change("login")
  await assert.rejects(env.api.get(path), { kind: "authentication" })
  assert.deepEqual(env.calls, [])
  assert.equal(env.owner.getSnapshot().status, "anonymous")
})

test("pre-aborted requests cannot renew, lock or dispatch", async t => {
  const env = await ready(t)
  t.mock.timers.setTime(now + 121000)
  const signal = AbortSignal.abort()
  await assert.rejects(env.api.get(path, { signal }), { kind: "cancelled" })
  await assert.rejects(env.api.post(path, {}, { signal }), { kind: "cancelled", dispatched: false })
  await assert.rejects(env.api.delete(path, { params: { version: 0 }, signal }), { kind: "cancelled", dispatched: false })
  assert.deepEqual(env.locks, [])
  assert.deepEqual(env.calls, [])
})

test("expired preflight, focus, visibility and pageshow share one renewal before GET and mutation", async t => {
  const env = await ready(t)
  t.mock.timers.setTime(now + 121000)
  const gate = pause()
  env.replies.refresh = async () => { await gate.wait(); return rotated() }
  const read = env.api.get(path)
  const write = env.api.put(path, {})
  env.resume()
  await gate.started
  assert.deepEqual(env.calls, ["csrf", "refresh"])
  gate.release()
  await Promise.all([read, write])
  assert.deepEqual(env.calls, [...rotation, "GET", "csrf", "PUT"])
  assert.ok(env.requests.every(request => bearer(request) === "Bearer new.access.value"))
})

test("only an opted-in read recovers, preserving query snapshot, session and cache", async t => {
  const env = await ready(t)
  env.client.setQueryData(["private"], "kept")
  env.reply = () => env.requests.length === 1 ? failure() : ok()
  const params = { first: 1 }
  const result = env.api.get(path, { params, replay: true })
  params.first = 2
  assert.deepEqual(await result, { value: 1 })
  assert.deepEqual(env.calls, ["GET", ...rotation, "GET"])
  assert.deepEqual(env.requests.map(bearer), ["Bearer test.access.value", "Bearer new.access.value"])
  assert.ok(env.requests.every(request => request.url.endsWith("?first=1")))
  assert.equal(env.client.getQueryData(["private"]), "kept")
})

for (const [reason, reply, kind, options = safe] of [
  ["default GET", () => failure(), "authentication", {}],
  ["opted out", () => failure(), "authentication", { replay: false }],
  ["missing bearer", () => failure(401, "SECURITY_UNAUTHORIZED"), "authentication"],
  ["unknown code", () => failure(401, "OTHER"), "authentication"],
  ["invalid problem", () => Response.json({ status: 403, code: invalid }, { status: 401 }), "authentication"],
  ["malformed JSON", () => new Response("{"), "invalidResponse"],
  ["malformed 401", () => new Response("{", { status: 401 }), "authentication"],
  ["forbidden", () => failure(403, "SECURITY_ACCESS_DENIED"), "forbidden"],
  ["rate limited", () => failure(429, "AUTH_RATE_LIMIT_EXCEEDED"), "rateLimit"],
  ["validation infrastructure", () => failure(500, "AUTH_ACCESS_TOKEN_VALIDATION_FAILED"), "http"],
  ["unavailable", () => failure(503, "AUTH_RATE_LIMIT_UNAVAILABLE"), "http"],
  ["network", () => { throw new TypeError("Failed to fetch") }, "network"],
]) {
  test(reason + " never triggers recovery", async t => {
    const env = await ready(t)
    env.reply = reply
    await assert.rejects(env.api.get(path, options), { kind })
    assert.deepEqual(env.calls, ["GET"])
  })
}

test("a second 401 is terminal even through the configured QueryClient", async t => {
  const env = await ready(t)
  env.reply = () => failure()
  await assert.rejects(env.client.fetchQuery({
    queryKey: ["fixture", user.userId],
    queryFn: ({ signal }) => env.api.get(path, { signal, replay: true }),
  }), { code: invalid, status: 401 })
  assert.deepEqual(env.calls, ["GET", ...rotation, "GET"])
  assert.equal(env.owner.getSnapshot().status, "authenticated")
})

for (const identical of [true, false]) {
  test("delayed 401 compares wire material, identical=" + identical, async t => {
    const env = await ready(t)
    t.mock.timers.tick(89000)
    const old = tokens.getAccessToken()
    const gate = pause()
    env.reply = async () => {
      if (env.requests.length > 1) return ok()
      await gate.wait()
      return failure()
    }
    if (identical) env.replies.refresh = () => rotated(old.accessToken)
    const read = env.api.get(path, safe)
    await gate.started
    t.mock.timers.tick(1000)
    await env.owner.whenSettled()
    assert.ok(old !== tokens.getAccessToken())
    gate.release()
    await read
    assert.deepEqual(env.calls, ["GET", ...rotation, ...(identical ? rotation : []), "GET"])
  })
}

test("100 concurrent invalid-token GETs share one rotation and replay each original once", async t => {
  const env = await ready(t)
  const allSent = Promise.withResolvers()
  env.reply = async request => {
    if (bearer(request) === "Bearer new.access.value") return ok()
    if (env.requests.length === 100) allSent.resolve()
    await allSent.promise
    return failure()
  }
  const results = await Promise.all(Array.from({ length: 100 }, (_, id) =>
    env.api.get(path, { params: { id }, replay: true })))
  assert.ok(results.every(result => result.value === 1))
  assert.deepEqual(env.calls, [...Array(100).fill("GET"), ...rotation, ...Array(100).fill("GET")])
  const originals = env.requests.filter(request => bearer(request) === "Bearer test.access.value")
  const replays = env.requests.filter(request => bearer(request) === "Bearer new.access.value")
  assert.equal(new Set(originals.map(request => request.url)).size, 100)
  assert.deepEqual(replays.map(request => request.url).sort(), originals.map(request => request.url).sort())
  const count = name => env.calls.filter(call => call === name).length
  t.diagnostic(JSON.stringify({ originals: originals.length, csrf: count("csrf"), refresh: count("refresh"),
    me: count("me"), replays: replays.length }))
})

test("scheduled rotation, new requests and in-flight 401 join the same renewal", async t => {
  const env = await ready(t)
  const gate = pause()
  env.reply = () => env.requests.length === 1 ? failure() : ok()
  env.replies.refresh = async () => { await gate.wait(); return rotated() }
  t.mock.timers.tick(89000)
  const first = env.api.get(path, safe)
  t.mock.timers.tick(1000)
  await gate.started
  const second = env.api.get(path, safe)
  env.resume()
  gate.release()
  await Promise.all([first, second])
  assert.deepEqual(env.calls, ["GET", ...rotation, "GET", "GET"])
})

for (const all of [false, true]) {
  test("aborting " + (all ? "all callers" : "one caller") + " cannot abandon an in-flight rotation", async t => {
    const env = await ready(t)
    const gate = pause()
    env.reply = request => bearer(request) === "Bearer test.access.value" ? failure() : ok()
    env.replies.refresh = async () => { await gate.wait(); return rotated() }
    const controllers = [new AbortController(), new AbortController()]
    const [first, second] = controllers.map(({ signal }) => env.api.get(path, { signal, replay: true }))
    await gate.started
    const cancelled = [assert.rejects(first, { kind: "cancelled" })]
    if (all) cancelled.push(assert.rejects(second, { kind: "cancelled" }))
    controllers[0].abort()
    if (all) controllers[1].abort()
    await Promise.all(cancelled)
    gate.release()
    if (!all) await second
    await env.owner.whenSettled()
    assert.deepEqual(env.calls, ["GET", "GET", ...rotation, ...(all ? [] : ["GET"])])
    assert.equal(env.read().state, "ready")
  })
}

for (const step of ["refresh", "me"]) {
  test(step + " failure ends recovery and preserves safe authentication details", async t => {
    const env = await ready(t)
    env.reply = () => failure()
    env.replies[step] = () => step === "me" ? failure() : Response.json(
      { code: "AUTH_RATE_LIMIT_EXCEEDED" }, { status: 429, headers: { "Retry-After": "37" } })
    await assert.rejects(env.api.get(path, safe), step === "me" ? { status: 401, code: invalid }
      : { status: 429, kind: "rateLimit", code: "AUTH_RATE_LIMIT_EXCEEDED", retryAfterSeconds: 37 })
    assert.deepEqual(env.calls, ["GET", "csrf", "refresh", ...(step === "me" ? ["me"] : [])])
    assert.equal(env.owner.getSnapshot().status, "anonymous")
  })
}

for (const phase of ["preflight", "recovery"]) {
  test("cross-tab login during " + phase + " lock wait prevents further dispatch", async t => {
    const env = await ready(t)
    const gate = pause()
    env.beforeGrant = gate.wait
    env.reply = () => failure()
    if (phase === "preflight") t.mock.timers.setTime(now + 121000)
    const read = env.api.get(path, safe)
    await gate.started
    env.change("login")
    gate.release()
    await assert.rejects(read, { kind: "cancelled" })
    assert.deepEqual(env.calls, phase === "preflight" ? [] : ["GET"])
  })
}

test("HMR replacement drains shared rotation and cannot receive obsolete replays", async t => {
  const env = await ready(t)
  const gate = pause()
  env.reply = () => failure()
  env.replies.refresh = gate.wait
  const reads = [env.api.get(path, safe), env.api.get(path, safe)]
  await gate.started
  const next = env.open()
  const init = next.initialize(env.owner.dispose())
  gate.release()
  await Promise.all(reads.map(read => assert.rejects(read, { kind: "cancelled" })))
  await init
  assert.deepEqual(env.calls, ["GET", "GET", "csrf", "refresh"])
  await next.actions.signIn({ email: user.email, password: "fixture" })
  await assert.rejects(env.api.get(path), { kind: "cancelled" })
  assert.ok(tokens.getAccessToken())
})

for (const [reason, reply] of [
  ["success", ok], ["401", () => failure()], ["403", () => failure(403, "SECURITY_ACCESS_DENIED")],
  ["network error", () => { throw new TypeError("Failed to fetch") }],
]) {
  test("delayed GET " + reason + " cannot affect a replacement login or its cache", async t => {
    const env = await ready(t)
    env.client.setQueryData(["fixture"], "old")
    const gate = pause()
    env.reply = async () => { await gate.wait(); return reply() }
    const read = env.api.get(path, safe)
    await gate.started
    env.change("login")
    env.notify()
    const replacement = { ...user, userId: 2, email: "second@example.test" }
    env.replies.login = () => rotated("other.test.value", replacement)
    env.replies.me = () => Response.json(replacement)
    await env.owner.actions.signIn({ email: replacement.email, password: "fixture" })
    assert.equal(env.client.getQueryData(["fixture"]), undefined)
    env.client.setQueryData(["fixture"], "new")
    gate.release()
    await assert.rejects(read, { kind: "cancelled", code: null, status: null })
    assert.equal(env.owner.getSnapshot().user.userId, 2)
    assert.equal(env.client.getQueryData(["fixture"]), "new")
    assert.deepEqual(env.calls, ["GET", "csrf", "login", "me"])
  })
}

test("missed cross-tab change discards a late success without a notification", async t => {
  const env = await ready(t)
  env.reply = () => { env.change("login"); return ok() }
  await assert.rejects(env.api.get(path), { kind: "cancelled" })
  assert.equal(env.owner.getSnapshot().status, "anonymous")
})

test("a changed identity on rotation clears incompatible data and never replays", async t => {
  const env = await ready(t)
  env.client.setQueryData(["fixture"], "old")
  env.reply = () => failure()
  const other = { ...user, userId: 2 }
  env.replies.refresh = () => rotated("other.test.value", other)
  env.replies.me = () => Response.json(other)
  await assert.rejects(env.api.get(path, safe), { kind: "invalidResponse" })
  assert.equal(env.client.getQueryData(["fixture"]), undefined)
  assert.deepEqual(env.calls, ["GET", ...rotation])
})

test("Query cancellation propagates to replay fetch and does not populate the cache", async t => {
  const env = await ready(t)
  const sent = Promise.withResolvers()
  env.reply = request => {
    if (env.requests.length === 1) return failure()
    sent.resolve(request)
    return pendingFetch(request)
  }
  const queryKey = ["fixture", user.userId]
  const outcome = assert.rejects(env.client.fetchQuery({
    queryKey, queryFn: ({ signal }) => env.api.get(path, { signal, replay: true }),
  }))
  const replay = await sent.promise
  await env.client.cancelQueries({ queryKey })
  await outcome
  assert.equal(replay.signal.aborted, true)
  assert.equal(env.client.getQueryData(queryKey), undefined)
  assert.deepEqual(env.calls, ["GET", ...rotation, "GET"])
})

for (const [reason, reply, kind] of [
  ["invalid CSRF", () => Response.json({ token: "bad" }), "invalidResponse"],
  ["CSRF rejection", () => failure(403, "SECURITY_ACCESS_DENIED"), "forbidden"],
  ["CSRF network error", () => { throw new TypeError("Failed to fetch") }, "network"],
]) {
  test(reason + " is a proven pre-dispatch failure", async t => {
    const env = await ready(t)
    env.replies.csrf = reply
    await assert.rejects(env.api.post(path, {}), { kind, dispatched: false })
    assert.deepEqual(env.calls, ["csrf"])
    assert.equal(env.held, false)
  })
}

for (const phase of ["lock", "csrf"]) {
  for (const method of ["PATCH", "DELETE"]) {
    for (const reason of ["expiry", "abort", "login"]) {
      test(`${reason} while waiting for ${phase} prevents ${method}`, async t => {
        const env = await ready(t)
        const gate = pause()
        if (phase === "lock") env.beforeGrant = gate.wait
        else env.replies.csrf = gate.wait
        const controller = new AbortController()
        const { signal } = controller
        const write = method === "PATCH"
          ? env.api.patch(path, {}, { signal })
          : env.api.delete(path, { params: { version: 0 }, signal })
        await gate.started
        if (reason === "abort") controller.abort()
        if (reason === "expiry") t.mock.timers.setTime(now + 121000)
        if (reason === "login") env.change("login")
        assert.equal(env.held, phase === "csrf")
        gate.release()
        await assert.rejects(write, { kind: reason === "expiry" ? "authentication" : "cancelled", dispatched: false })
        assert.equal(env.held, false)
        assert.deepEqual(env.calls, phase === "lock" ? [] : ["csrf"])
      })
    }
  }
}

test("timer due during a mutation renews once after settlement and before the next mutation", async t => {
  const env = await ready(t)
  t.mock.timers.tick(89000)
  const gate = pause()
  env.reply = async () => { if (env.requests.length === 1) await gate.wait(); return ok() }
  const first = env.api.post(path, {})
  const second = env.api.delete(path, { params: { version: 0 } })
  await gate.started
  t.mock.timers.tick(1000)
  env.resume()
  env.resume()
  assert.equal(env.held, true)
  assert.deepEqual(env.calls, ["csrf", "POST"])
  gate.release()
  await Promise.all([first, second])
  assert.deepEqual(env.calls, ["csrf", "POST", ...rotation, "csrf", "DELETE"])
  assert.equal(env.locks.length, 3)
  assert.deepEqual(env.requests.map(bearer), ["Bearer test.access.value", "Bearer new.access.value"])
  assert.equal(env.requests[1].url, origin + "/api" + path + "?version=0")
  assert.equal(env.owner.getSnapshot().status, "authenticated")
})

test("an eligible 401 waits outside a mutation lock and shares the queued renewal", async t => {
  const env = await ready(t)
  const gate = pause()
  const rejected = Promise.withResolvers()
  env.reply = async request => {
    if (request.method === "POST") await gate.wait()
    else if (bearer(request) === "Bearer test.access.value") return failure()
    return ok()
  }
  env.owner.subscribe(() => {
    if (env.owner.getSnapshot().status === "refreshing") rejected.resolve()
  })
  const write = env.api.post(path, {})
  await gate.started
  const read = env.api.get(path, safe)
  await rejected.promise
  assert.equal(env.locks.length, 1)
  gate.release()
  await Promise.all([write, read])
  assert.deepEqual(env.calls, ["csrf", "POST", "GET", ...rotation, "GET"])
  assert.equal(env.locks.length, 2)
})

const mutationFailures = [
  ["401", () => failure(), { kind: "authentication", status: 401, code: invalid }],
  ["403", () => failure(403, "SECURITY_ACCESS_DENIED"), { kind: "forbidden", status: 403 }],
  ["network failure", () => { throw new TypeError("Failed to fetch") }, { kind: "network" }],
]
const conflict = ["409", () => failure(409, "COM_STATE_CONFLICT"), {
  kind: "http", status: 409, code: "COM_STATE_CONFLICT",
}]

for (const method of ["PUT", "DELETE"]) {
  const cases = method === "DELETE" ? [...mutationFailures, conflict] : mutationFailures
  for (const [reason, reply, expected] of cases) {
    test(`${method} after ${reason} is never recovered, replayed or retried by Query`, async t => {
      const env = await ready(t)
      env.reply = reply
      const mutation = env.client.getMutationCache().build(env.client, {
        mutationFn: () => method === "DELETE"
          ? env.api.delete(path, { params: { version: 7 } })
          : env.api.put(path, {}),
      })
      await assert.rejects(mutation.execute(), { ...expected, dispatched: true })
      assert.deepEqual(env.calls, ["csrf", method])
      const query = method === "DELETE" ? "?version=7" : ""
      assert.equal(env.requests[0].url, origin + "/api" + path + query)
      assert.equal(env.held, false)
      assert.equal(env.owner.getSnapshot().status, "authenticated")
    })
  }
}

for (const phase of ["GET", "csrf", "POST", "DELETE"]) {
  test(phase + " timeout settles once after ten seconds without retry", async t => {
    const env = await ready(t)
    const sent = Promise.withResolvers()
    const stall = request => { sent.resolve(); return pendingFetch(request) }
    if (phase === "csrf") env.replies.csrf = stall
    else env.reply = stall
    const read = phase === "GET"
    const result = phase === "DELETE"
      ? env.api.delete(path, { params: { version: 0 } })
      : read ? env.api.get(path, safe) : env.api.post(path, {})
    await sent.promise
    t.mock.timers.tick(10000)
    await assert.rejects(result, read ? { kind: "timeout" } : { kind: "timeout", dispatched: phase !== "csrf" })
    assert.deepEqual(env.calls, read ? ["GET"] : phase === "csrf" ? ["csrf"] : ["csrf", phase])
    assert.equal(env.held, false)
  })
}

test("cancellation after mutation dispatch has an unknown server outcome", async t => {
  const env = await ready(t)
  const sent = Promise.withResolvers()
  const controller = new AbortController()
  env.reply = request => { sent.resolve(); return pendingFetch(request) }
  const write = env.api.delete(path, { params: { version: 0 }, signal: controller.signal })
  await sent.promise
  controller.abort()
  await assert.rejects(write, { kind: "cancelled", dispatched: true })
  assert.deepEqual(env.calls, ["csrf", "DELETE"])
  assert.equal(env.held, false)
})

test("late mutation success and queued work cannot cross an owner replacement", async t => {
  const env = await ready(t)
  const gate = pause()
  env.reply = async () => { await gate.wait(); return ok() }
  const first = env.api.post(path, {})
  const next = env.api.delete(path, { params: { version: 0 } })
  await gate.started
  const replacement = env.open()
  const init = replacement.initialize(env.owner.dispose())
  gate.release()
  await Promise.all([assert.rejects(first, { kind: "cancelled", dispatched: true }),
    assert.rejects(next, { kind: "cancelled", dispatched: false }), init])
  assert.deepEqual(env.calls, ["csrf", "POST", ...rotation])
  assert.equal(replacement.getSnapshot().status, "authenticated")
})

test("queued DELETE with params cannot cross a Tenant Context change", async t => {
  const env = await ready(t)
  const tenant = tenantId => Response.json({
    accessToken: "tenant.access." + tenantId, tokenType: "Bearer", expiresIn: 120,
    user, scope: "TENANT", tenantId,
  })
  env.replies["tenant-context"] = () => tenant("101")
  await env.owner.actions.selectTenant("101")
  assert.equal(env.owner.getSnapshot().tenantId, "101")
  env.calls.length = 0

  const refresh = pause()
  env.replies.refresh = async () => {
    await refresh.wait()
    return tenant("102")
  }
  t.mock.timers.tick(90000)
  await refresh.started
  const oldDelete = assert.rejects(env.api.delete(path, { params: { version: 0 } }), {
    kind: "cancelled", dispatched: false,
  })
  refresh.release()
  await Promise.all([env.owner.whenSettled(), oldDelete])
  assert.equal(env.owner.getSnapshot().tenantId, "102")
  assert.deepEqual(env.calls, rotation)
  assert.deepEqual(env.requests, [])

  await env.api.delete(path, { params: { version: 1 } })
  assert.deepEqual(env.calls, [...rotation, "csrf", "DELETE"])
  assert.equal(bearer(env.requests[0]), "Bearer tenant.access.102")
})

test("another tab's pending rotation blocks business dispatch until ready", async t => {
  const env = await ready(t)
  env.change("refresh")
  const pending = { ...env.read(), state: "pending" }
  env.raw = JSON.stringify(pending)
  await assert.rejects(env.api.get(path), { kind: "busy" })
  await assert.rejects(env.api.delete(path), { kind: "busy", dispatched: false })
  assert.deepEqual(env.calls, [])
  env.raw = JSON.stringify({ ...pending, state: "ready", revision: pending.revision + 1 })
  await env.api.get(path)
  assert.deepEqual(env.calls, ["GET"])
})

test("a cancelled queued mutation cannot unblock a later mutation prematurely", async t => {
  const env = await ready(t)
  const gate = pause()
  env.reply = async () => {
    if (env.requests.length === 1) await gate.wait()
    return ok()
  }
  const first = env.api.post(path, {})
  await gate.started
  const controller = new AbortController()
  const second = env.api.patch(path, {}, { signal: controller.signal })
  const last = env.api.delete(path)
  controller.abort()
  await assert.rejects(second, { kind: "cancelled", dispatched: false })
  assert.deepEqual(env.calls, ["csrf", "POST"])
  gate.release()
  await Promise.all([first, last])
  assert.deepEqual(env.calls, ["csrf", "POST", "csrf", "DELETE"])
})

test("mutation preflight preserves a failed renewal without dispatching the business request", async t => {
  const env = await ready(t)
  t.mock.timers.setTime(now + 121000)
  env.replies.refresh = () => failure(401, "AUTH_REFRESH_TOKEN_INVALID")
  await assert.rejects(env.api.post(path, {}), {
    status: 401, code: "AUTH_REFRESH_TOKEN_INVALID", kind: "authentication", dispatched: false,
  })
  assert.deepEqual(env.calls, ["csrf", "refresh"])
})

test("a delayed 401 cannot cross an explicit login with identical user, token and expiry", async t => {
  const env = await ready(t)
  const gate = pause()
  env.reply = async () => { await gate.wait(); return failure() }
  const read = env.api.get(path, safe)
  await gate.started
  env.change("login")
  env.notify()
  await env.owner.actions.signIn({ email: user.email, password: "fixture" })
  gate.release()
  await assert.rejects(read, { kind: "cancelled" })
  assert.deepEqual(env.calls, ["GET", "csrf", "login", "me"])
})

test("non-JSON 401 with an apparent error code cannot trigger rotation", async t => {
  const env = await ready(t)
  env.reply = () => new Response(JSON.stringify({ code: invalid }), { status: 401 })
  await assert.rejects(env.api.get(path, safe), { status: 401, code: null })
  assert.deepEqual(env.calls, ["GET"])
})

test("logout blocks new GET and mutation dispatch even during synchronous cache removal", async t => {
  const env = await ready(t)
  const post = pause()
  env.replies.logout = post.wait
  const key = ["fixture"]
  env.client.setQueryData(key, "private")
  let read
  const off = env.client.getQueryCache().subscribe(event => {
    if (event.type === "removed") read = assert.rejects(env.api.get(path, safe), { kind: "authentication" })
  })
  const ending = env.owner.actions.signOut()
  off()
  assert.ok(read)
  await read
  await post.started
  await assert.rejects(env.api.get(path, safe), { kind: "authentication" })
  await assert.rejects(env.api.post(path, {}), { kind: "authentication", dispatched: false })
  post.release()
  await ending
  assert.deepEqual(env.calls, ["csrf", "logout"])
  assert.equal(env.client.getQueryData(key), undefined)
})

for (const outcome of ["success", "401"]) {
  test(`delayed GET ${outcome} cannot cross logout and a new login or initiate recovery`, async t => {
    const env = await ready(t)
    const gate = pause()
    env.reply = async () => { await gate.wait(); return outcome === "401" ? failure() : ok() }
    const read = env.api.get(path, safe)
    await gate.started
    await env.owner.actions.signOut()
    await env.owner.actions.signIn({ email: user.email, password: "fixture" })
    env.client.setQueryData(["fixture"], "replacement")
    const replacement = tokens.getAccessToken()
    gate.release()
    await assert.rejects(read, { kind: "cancelled" })
    assert.equal(env.client.getQueryData(["fixture"]), "replacement")
    assert.ok(replacement && tokens.getAccessToken() === replacement)
    assert.deepEqual(env.calls, ["GET", "csrf", "logout", "csrf", "login", "me"])
  })
}

test("clearing a delayed protected query during logout cancels delivery and prevents cache refill", async t => {
  const env = await ready(t)
  const gate = pause()
  const key = ["fixture"]
  env.reply = async () => { await gate.wait(); return ok() }
  let request
  const query = env.client.fetchQuery({ queryKey: key, queryFn: () => {
    request = env.api.get(path, safe)
    return request
  } })
  const cancelled = assert.rejects(query)
  await gate.started
  await env.owner.actions.signOut()
  gate.release()
  await Promise.all([cancelled, assert.rejects(request, { kind: "cancelled" })])
  assert.equal(env.client.getQueryData(key), undefined)
  assert.deepEqual(env.calls, ["GET", "csrf", "logout"])
})

test("logout stops GET replay after recovery has entered refresh", async t => {
  const env = await ready(t)
  const gate = pause()
  env.reply = () => failure()
  env.replies.refresh = gate.wait
  const read = assert.rejects(env.api.get(path, safe), { kind: "cancelled" })
  await gate.started
  const ending = env.owner.actions.signOut()
  gate.release()
  await Promise.all([read, ending])
  assert.deepEqual(env.calls, ["GET", "csrf", "refresh", "csrf", "logout"])
})

for (const method of ["GET", "POST"]) {
  test(`remote logout before ${method} delivery isolates the replacement login`, async t => {
    const env = await ready(t)
    const remoteTokens = await import("../src/features/auth/lib/accessToken.js?protectedRemote")
    const cache = new QueryClient()
    const other = createAuthOwner(cache, { origin, browser: env.browser, tokens: remoteTokens })
    t.after(() => other.dispose())
    await other.initialize()
    const gate = pause()
    const key = ["fixture"]
    env.client.setQueryData(key, "old")
    let waiting
    let read
    if (method === "GET") {
      env.reply = async () => { await gate.wait(); return failure() }
      const query = env.client.fetchQuery({ queryKey: key, staleTime: 0, queryFn: () => {
        read = env.api.get(path, safe)
        return read
      } })
      waiting = assert.rejects(query)
    } else {
      // Another tab can acquire the lock only after the mutation transport settles.
      const locks = env.browser.navigator.locks
      const request = locks.request.bind(locks)
      locks.request = async (...args) => {
        locks.request = request
        const result = await request(...args)
        await gate.wait()
        return result
      }
      waiting = assert.rejects(env.api.post(path, {}), { kind: "cancelled", dispatched: true })
    }
    await gate.started
    assert.equal(env.held, false)
    if (method === "GET") waiting = Promise.all([waiting, assert.rejects(read, { kind: "cancelled" })])
    await other.actions.signOut()
    if (method === "GET") {
      env.browser.dispatchEvent(Object.assign(new Event("storage"), { key: "tsunagu-work.auth.control" }))
      assert.equal(env.owner.getSnapshot().logoutNotice, "auth.sessionEndedElsewhere")
      assert.equal(env.client.getQueryData(key), undefined)
    }
    await other.actions.signIn(credentials)
    cache.setQueryData(key, "new")
    const replacement = remoteTokens.getAccessToken()
    gate.release()
    await waiting
    assert.equal(tokens.getAccessToken(), null)
    assert.equal(env.client.getQueryData(key), undefined)
    assert.ok(replacement && remoteTokens.getAccessToken() === replacement)
    assert.equal(cache.getQueryData(key), "new")
    const business = method === "GET" ? ["GET"] : ["csrf", "POST"]
    assert.deepEqual(env.calls, [...rotation, ...business, "csrf", "logout", "csrf", "login", "me"])
  })
}

for (const dispatched of [false, true]) {
  test(`logout preserves mutation dispatch metadata and drains the queue, dispatched=${dispatched}`, async t => {
    const env = await ready(t)
    const gate = pause()
    if (dispatched) env.reply = async () => { await gate.wait(); return failure() }
    else env.replies.csrf = gate.wait
    const first = assert.rejects(env.api.post(path, {}), { kind: "cancelled", dispatched })
    const queued = assert.rejects(env.api.delete(path), { kind: "cancelled", dispatched: false })
    await gate.started
    t.mock.timers.setTime(now + 91000)
    env.resume()
    const ending = env.owner.actions.signOut()
    assert.ok(env.held)
    gate.release()
    await Promise.all([first, queued, ending, env.owner.whenSettled()])
    assert.deepEqual(env.calls, dispatched ? ["csrf", "POST", "csrf", "logout"] : ["csrf", "csrf", "logout"])
    assert.equal(env.owner.getSnapshot().notice, null)
    assert.equal(env.read().state, "blocked")
  })
}
