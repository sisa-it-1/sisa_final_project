import assert from "node:assert/strict"
import { test } from "node:test"
import { credentials, now, pause, record, tokens } from "./authOwnerFixture.js"
import { challenge, enabled, fixture, input, openGuest, preparation, result } from "./googleFixture.js"
import { googleControls, googleView } from "../src/features/auth/lib/googleAuthUi.js"
import { createGoogleAuthLifecycle, takeGoogleRequest } from "../src/features/auth/lib/googleAuthLifecycle.js"
import { googleChallenge, googleLogin } from "../src/features/auth/api/authApi.js"

async function page(t, initial = null) {
  const env = fixture(t, initial)
  const owner = await openGuest(env)
  const host = env.browser.document.createElement("div")
  return { env, owner, google: owner.actions.google, host }
}

for (const change of ["reparent", "remove marker", "replace document"]) {
  test("a connected GIS child cannot authorize login after host change: " + change, async t => {
    const { env, google, host } = await page(t)
    await google.prepare()
    assert.ok(google.renderButton(host))
    if (change === "reparent") {
      const other = env.browser.document.createElement("div")
      other.appendChild(host.children.pop())
    } else if (change === "remove marker") host.hasAttribute = () => false
    else host.ownerDocument = {}
    const { callback } = env.gis.configs[0]
    await assert.rejects(callback(input), { kind: "cancelled" })
    assert.equal(callback(input), undefined)
    assert.deepEqual(env.calls, preparation)
    assert.equal(env.raw, null)
    assert.equal(env.googleHeld, false)
  })
}

test("a refused host remains a rendering failure through synchronous abort and settlement", async t => {
  const { env, google, owner, host } = await page(t)
  let rejection
  const controls = googleControls(google, value => { rejection = value })
  await controls.prepare(google.getSnapshot())
  const sibling = env.browser.document.createElement("div")
  host.appendChild(sibling)
  controls.render(google.getSnapshot(), host, "ja")
  assert.equal(google.getSnapshot().status, "settling")
  await owner.whenSettled()
  const snapshot = google.getSnapshot()
  const view = googleView(snapshot, "anonymous", false, rejection?.snapshot === snapshot ? rejection.message : null)
  assert.equal(view.message?.key, "googleAuth.rendering")
  assert.equal(view.progress, null)
  assert.ok(view.reload)
  assert.deepEqual(host.children, [sibling])
  assert.equal(env.gis.buttons.length, 0)
  assert.deepEqual(env.calls, preparation)
})

for (const action of ["signIn", "signup"]) {
  test("unchanged Google snapshot cannot authorize reload during " + action, async t => {
    const { env, google, owner } = await page(t)
    await google.prepare()
    google.cancel()
    await owner.whenSettled()
    const snapshot = google.getSnapshot()
    assert.ok(googleView(snapshot, "anonymous").reload)
    const gate = pause()
    env.replies.csrf = gate.wait
    env.replies.signup = () => Response.json({
      ...result.user, status: "PENDING", verificationDeliveryStatus: "SENT",
    }, { status: 201 })
    const request = owner.actions[action]({ ...credentials, displayName: "Test" })
    try {
      await gate.started
      assert.equal(google.getSnapshot(), snapshot)
      assert.equal(owner.actions.canStartGuestAction(), false)
    } finally {
      gate.release()
      await request
    }
    assert.equal(owner.actions.canStartGuestAction(), action === "signup")
  })
}

test("guest eligibility checks durable state even before a missed notification", async t => {
  const { env, google, owner } = await page(t)
  const snapshot = google.getSnapshot()
  env.raw = JSON.stringify({ ...record, state: "uncertain" })
  assert.equal(owner.actions.canStartGuestAction(), false)
  assert.equal(owner.getSnapshot().notice, "auth.uncertain")
  assert.equal(google.getSnapshot(), snapshot)
  assert.deepEqual(env.calls, [])
})

test("wrong-kind tickets never dispatch and consumed tickets are unusable", async t => {
  const env = fixture(t)
  const control = { status: "missing", reconcile() {}, capture: () => null }
  const seen = []
  const lifecycle = createGoogleAuthLifecycle({ browser: env.browser, env: enabled }, {
    control, generation: () => 0, requireGuest() {},
    async challenge(signal, issue) {
      const ticket = issue(null, () => seen.push("challenge"))
      await assert.rejects(googleLogin(ticket), { kind: "authentication" })
      takeGoogleRequest(ticket, "challenge").beforePost()
      await assert.rejects(googleChallenge(ticket), { kind: "authentication" })
      return { ...challenge, expiresAt: now + challenge.expiresIn * 1000 }
    },
    async submit(ticket, signal, guards) {
      await assert.rejects(googleLogin(ticket), { kind: "authentication" })
      guards.beforePending(null)
      await assert.rejects(googleChallenge(ticket), { kind: "authentication" })
      const request = takeGoogleRequest(ticket, "login")
      assert.equal(request.credential, input.credential)
      await assert.rejects(googleLogin(ticket), { kind: "authentication" })
      guards.beforePost()
      seen.push("login")
    },
  })
  for (const invalid of [null, undefined, 0, {}, Object.freeze({ kind: "login" })]) {
    await assert.rejects(googleLogin(invalid), { kind: "authentication" })
    await assert.rejects(googleChallenge(invalid), { kind: "authentication" })
  }
  await lifecycle.actions.prepare()
  assert.ok(lifecycle.actions.renderButton(env.browser.document.createElement("div")))
  await env.gis.configs[0].callback(input)
  assert.deepEqual(seen, ["challenge", "login"])
  assert.deepEqual(env.calls, [])
})

test("expiry at the durable ready write still prevents candidate commitment", async t => {
  const { env, owner, google, host } = await page(t)
  await google.prepare()
  assert.ok(google.renderButton(host))
  const storage = env.browser.localStorage
  const write = storage.setItem
  storage.setItem = (key, value) => {
    write(key, value)
    if (env.read().state === "ready") t.mock.timers.setTime(now + result.expiresIn * 1000)
  }
  await assert.rejects(env.gis.configs[0].callback(input), { kind: "authentication" })
  assert.equal(owner.getSnapshot().status, "anonymous")
  assert.equal(tokens.getAccessToken(), null)
  assert.equal(env.read().state, "blocked")
})

test("same-document logout after Google success requires explicit reload", async t => {
  const { env, google, owner, host } = await page(t)
  await google.prepare()
  assert.ok(google.renderButton(host))
  await env.gis.configs[0].callback(input)
  await owner.actions.signOut()
  const snapshot = google.getSnapshot()
  const view = googleView(snapshot, owner.getSnapshot().status)
  assert.equal(snapshot.status, "succeeded")
  assert.ok(view.reload && !view.prepare)
  await assert.rejects(google.prepare(), { kind: "reloadRequired" })
  assert.equal(env.gis.configs.length, 1)
})

for (const [name, reply] of [
  ["invalid profile email", () => Response.json({ ...result, user: { ...result.user, email: "invalid" } })],
  ["non-JSON media type", () => new Response(JSON.stringify(result), { status: 200 })],
]) {
  for (const logout of [false, true]) {
    test(name + " cannot acknowledge a Google login" + (logout ? " or authorize queued logout" : ""), async t => {
      const { env, google, owner, host } = await page(t, { ...record, state: "blocked" })
      await google.prepare()
      assert.ok(google.renderButton(host))
      const gate = pause()
      env.replies["google/login"] = async () => {
        await gate.wait()
        return reply()
      }
      const pending = env.gis.configs[0].callback(input)
      await gate.started
      const ending = logout ? owner.actions.signOut() : undefined
      gate.release()
      const [login, exit] = await Promise.allSettled([pending, ending])
      assert.deepEqual(env.calls, [...preparation, "csrf", "google/login"])
      assert.equal(login.reason?.kind, "invalidResponse")
      if (logout) assert.equal(exit.reason?.kind, "cancelled")
      assert.equal(env.read().state, "uncertain")
      assert.equal(owner.getSnapshot().notice, "auth.uncertain")
      assert.equal(tokens.getAccessToken(), null)
    })
  }
}

test("a late Google lock grant after HMR cannot start a stale challenge", async t => {
  const { env, owner, google } = await page(t)
  const gate = pause()
  env.beforeGoogleGrant = gate.wait
  const locks = env.browser.navigator.locks
  const request = locks.request
  let delayed
  locks.request = (...args) => {
    const result = request(...args)
    delayed ??= result
    return result
  }
  const preparing = assert.rejects(google.prepare(), { kind: "cancelled" })
  await gate.started
  const successor = env.open({ env: enabled })
  await successor.initialize(owner.dispose())
  await preparing
  assert.equal(owner.actions.canStartGuestAction(), false)
  delete env.beforeGoogleGrant
  gate.release()
  await assert.rejects(delayed, { kind: "cancelled" })
  assert.equal(env.googleHeld, false)
  assert.deepEqual(env.calls, [])
  await successor.actions.google.prepare()
  assert.equal(successor.actions.google.getSnapshot().status, "ready")
  assert.equal(env.gis.configs.length, 1)
  assert.deepEqual(env.calls, preparation)
  await successor.dispose()
  assert.equal(env.googleHeld, false)
})

for (const phase of ["auth lock", "csrf", "challenge response"]) {
  test("a throttled preparation timer cannot extend the deadline during " + phase, async t => {
    const { env, google } = await page(t)
    const expire = () => t.mock.timers.setTime(now + 30000)
    if (phase === "auth lock") env.beforeGrant = expire
    if (phase === "csrf") env.replies.csrf = expire
    if (phase === "challenge response") {
      env.replies["google/challenge"] = () => {
        expire()
        return Response.json({ ...challenge, expiresIn: 300 })
      }
    }
    await assert.rejects(google.prepare(), { kind: "timeout" })
    assert.deepEqual(env.calls, phase === "auth lock" ? [] : phase === "csrf" ? ["csrf"] : preparation)
    assert.equal(env.gis.configs.length, 0)
    assert.equal(env.googleHeld || env.held, false)
  })
}

for (const invalid of [null, "{"]) {
  test("missing notification cannot conceal " + (invalid ? "malformed" : "deleted") + " storage", async t => {
    const { env, google, owner, host } = await page(t, { ...record, state: "blocked" })
    await google.prepare()
    assert.ok(google.renderButton(host))
    env.raw = invalid
    await assert.rejects(env.gis.configs[0].callback(input), { kind: "cancelled" })
    assert.equal(owner.getSnapshot().status, "unavailable")
    assert.equal(env.raw, invalid)
    assert.deepEqual(env.calls, preparation)
    assert.equal(env.googleHeld, false)
  })
}

test("non-finite monotonic time at callback cannot start a login", async t => {
  const { env, google, host } = await page(t)
  await google.prepare()
  assert.ok(google.renderButton(host))
  env.browser.performance.now = () => NaN
  await assert.rejects(env.gis.configs[0].callback(input), { kind: "expired" })
  assert.deepEqual(env.calls, preparation)
  assert.equal(env.raw, null)
})

test("local submissions cannot overtake a Google callback awaiting Me", async t => {
  const { env, google, owner, host } = await page(t)
  await google.prepare()
  assert.ok(google.renderButton(host))
  const gate = pause()
  env.replies.me = gate.wait
  const submitting = env.gis.configs[0].callback(input)
  try {
    await gate.started
    assert.equal(owner.actions.canStartGuestAction(), false)
    await assert.rejects(owner.actions.signup({ ...credentials, displayName: "Test" }), { kind: "busy" })
    await assert.rejects(owner.actions.signIn(credentials), { kind: "busy" })
  } finally {
    gate.release()
    await submitting
  }
  assert.equal(owner.getSnapshot().status, "authenticated")
  assert.deepEqual(env.calls, [...preparation, "csrf", "google/login", "me"])
})
