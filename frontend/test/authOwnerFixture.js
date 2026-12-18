import assert from "node:assert/strict"
import { after } from "node:test"
import { QueryClient } from "@tanstack/react-query"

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

function setup(t, initial = record, client = new QueryClient()) {
  t.mock.timers.enable({ apis: ["Date", "setTimeout"], now })
  const calls = []
  const locks = []
  let held = false
  let tail = Promise.resolve()
  let channel
  const env = {
    get held() { return held },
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
        // Remote observers can queue an inspection behind a live holder.
        const previous = tail
        const released = Promise.withResolvers()
        tail = released.promise
        await previous
        try {
          await env.beforeGrant?.()
          signal.throwIfAborted()
          assert.equal(held, false)
          held = true
          return await work()
        } finally {
          held = false
          released.resolve()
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
    if (env.business && request.url.startsWith(origin + "/api/fixtures/")) {
      assert.equal(held || request.method === "GET", true)
      calls.push(request.method)
      return env.business(request)
    }
    const path = request.url.slice((origin + "/api/auth/").length)
    calls.push(path)
    assert.ok(held)
    assert.ok(request.url === origin + "/api/auth/" + path)
    assert.equal(request.headers.has("Authorization"), path === "me" || path === "tenant-context")
    if (request.method === "POST") assert.ok(request.headers.get(csrf.headerName) === csrf.token)
    const reply = await env.replies[path]?.(request)
    if (reply) return reply
    if (path === "csrf") return Response.json(csrf)
    if (path === "logout") return new Response(null, { status: 204 })
    if (path === "refresh" || path === "login") {
      return Response.json({
        accessToken: "test.access.value", tokenType: "Bearer", expiresIn: env.expiresIn,
        user, scope: "ACCOUNT", tenantId: null,
      })
    }
    if (path === "me") return Response.json({ ...user, displayName: "Verified" })
    throw new Error("Unexpected request")
  })
  return env
}

export {
  createAuthOwner, credentials, login, now, origin, pause, record, rotation, setup, tokens, user,
}
