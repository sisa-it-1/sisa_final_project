import assert from "node:assert/strict"
import { getEventListeners } from "node:events"
import { test } from "node:test"
import { loadGoogleSdk } from "../src/features/auth/lib/googleSdk.js"

const source = "https://accounts.google.com/gsi/client"
const origin = "http://127.0.0.1:5174"

function setup(t) {
  t.mock.timers.enable({ apis: ["setTimeout"] })
  const clear = t.mock.method(globalThis, "clearTimeout")
  const fetch = t.mock.method(globalThis, "fetch", () => assert.fail("Unexpected request"))
  const api = { initialize: t.mock.fn(), renderButton: t.mock.fn() }
  const scripts = []
  class Script extends EventTarget {
    src = ""
    get isConnected() { return scripts.includes(this) }
    remove() {
      if (this.isConnected) scripts.splice(scripts.indexOf(this), 1)
    }
  }
  const document = {
    scripts,
    createElement: t.mock.fn(tag => {
      assert.equal(tag, "script")
      return new Script()
    }),
    head: {
      appendChild: t.mock.fn(script => scripts.push(script)),
    },
  }
  const browser = { document, location: { origin } }
  const env = {
    AUTH_ORIGIN: origin,
    VITE_GOOGLE_AUTH_ENABLED: "true",
    VITE_GOOGLE_CLIENT_ID: "fixture-only.apps.googleusercontent.com",
  }
  function install(id = api) {
    browser.google = { accounts: { id } }
  }
  t.after(() => {
    assert.equal(fetch.mock.callCount(), 0)
    assert.equal(api.initialize.mock.callCount(), 0)
    assert.equal(api.renderButton.mock.callCount(), 0)
  })
  return { browser, env, document, scripts, install, api, clear }
}

function cleaned(script, clear) {
  assert.equal(getEventListeners(script, "load").length, 0)
  assert.equal(getEventListeners(script, "error").length, 0)
  assert.equal(clear.mock.callCount(), 1)
}

test("import is inert and a browser without configuration cannot start loading", async t => {
  const { document } = setup(t)
  globalThis.document = document
  t.after(() => { delete globalThis.document })
  const module = await import("../src/features/auth/lib/googleSdk.js?fresh")
  await assert.rejects(module.loadGoogleSdk(), /disabled/)
  assert.equal(document.createElement.mock.callCount(), 0)
})

test("disabled, malformed or wrong-origin requests cannot create a script or reuse GIS", async t => {
  const { browser, env, document, install } = setup(t)
  await assert.rejects(loadGoogleSdk({ browser, env: { ...env, VITE_GOOGLE_AUTH_ENABLED: "false" } }), /disabled/)
  await assert.rejects(loadGoogleSdk({ browser, env: { ...env, VITE_GOOGLE_CLIENT_ID: "" } }), /disabled/)
  browser.location.origin = "http://localhost:5174"
  await assert.rejects(loadGoogleSdk({ browser, env }), /disabled/)
  install()
  await assert.rejects(loadGoogleSdk({ browser, env }), /disabled/)
  assert.equal(document.createElement.mock.callCount(), 0)
})

test("an available GIS API is reused without loading or initialization", async t => {
  const page = setup(t)
  page.install()
  assert.equal(await loadGoogleSdk(page), page.api)
  assert.equal(page.document.createElement.mock.callCount(), 0)
})

test("a document that cannot share loading state fails before script creation", async t => {
  const page = setup(t)
  Object.preventExtensions(page.document)
  await assert.rejects(loadGoogleSdk(page), /coordination unavailable/)
  assert.equal(page.document.createElement.mock.callCount(), 0)
})

test("concurrent callers and re-evaluated modules share one asynchronous script and outcome", async t => {
  const page = setup(t)
  const first = loadGoogleSdk(page)
  const other = await import("../src/features/auth/lib/googleSdk.js?hmr")
  assert.equal(other.loadGoogleSdk(page), first)
  await assert.rejects(other.loadGoogleSdk({ browser: page.browser }), /disabled/)
  assert.equal(loadGoogleSdk(page), first)
  const [script] = page.scripts
  assert.equal(script.src, source)
  assert.equal(script.async, true)
  assert.equal(getEventListeners(script, "load").length, 1)
  const detached = first.then(() => { throw new Error("Caller failed") })
  page.install()
  script.dispatchEvent(new Event("load"))
  await assert.rejects(detached, /Caller failed/)
  assert.equal(await first, page.api)
  assert.equal(await other.loadGoogleSdk(page), page.api)
  assert.equal(page.document.head.appendChild.mock.callCount(), 1)
  cleaned(script, page.clear)
})

for (const missing of ["id", "initialize", "renderButton"]) {
  test(`load without usable ${missing} rejects and cleans up`, async t => {
    const page = setup(t)
    const loading = loadGoogleSdk(page)
    if (missing !== "id") page.install({ ...page.api, [missing]: "invalid" })
    const [script] = page.scripts
    script.dispatchEvent(new Event("load"))
    await assert.rejects(loading, /loading failed/)
    cleaned(script, page.clear)
    await assert.rejects(loadGoogleSdk(page), /reload/)
    assert.equal(page.scripts.length, 1)
  })
}

test("a failed owned script is removed and only an explicit retry starts another load", async t => {
  const page = setup(t)
  const first = loadGoogleSdk(page)
  const second = loadGoogleSdk(page)
  const [script] = page.scripts
  script.dispatchEvent(new Event("error"))
  await Promise.all([assert.rejects(first), assert.rejects(second)])
  cleaned(script, page.clear)
  t.mock.timers.tick(20000)
  assert.equal(page.scripts.length, 0)
  const retry = loadGoogleSdk(page)
  const [replacement] = page.scripts
  assert.notEqual(replacement, script)
  script.dispatchEvent(new Event("error"))
  page.install()
  replacement.dispatchEvent(new Event("load"))
  assert.equal(await retry, page.api)
})

for (const method of ["createElement", "appendChild"]) {
  test(`${method} failure before insertion allows an explicit retry`, async t => {
    const page = setup(t)
    const target = method === "createElement" ? page.document : page.document.head
    target[method].mock.mockImplementationOnce(() => { throw new Error("DOM failure") })
    await assert.rejects(loadGoogleSdk(page), { message: "Google SDK loading failed" })
    assert.equal(page.scripts.length, 0)
    if (method === "appendChild") cleaned(page.document.createElement.mock.calls[0].result, page.clear)
    const retry = loadGoogleSdk(page)
    page.install()
    page.scripts[0].dispatchEvent(new Event("load"))
    assert.equal(await retry, page.api)
  })
}

test("an insertion error after attachment cannot authorize a competing load", async t => {
  const page = setup(t)
  page.document.head.appendChild.mock.mockImplementationOnce(script => {
    page.scripts.push(script)
    throw new Error("DOM failure")
  })
  await assert.rejects(loadGoogleSdk(page), /loading failed/)
  assert.equal(page.scripts.length, 1)
  await assert.rejects(loadGoogleSdk(page), /reload/)
  cleaned(page.scripts[0], page.clear)
})

test("timeout blocks reinsertion across reloads of the module but allows late API reuse", async t => {
  const page = setup(t)
  const loading = loadGoogleSdk(page)
  const [script] = page.scripts
  t.mock.timers.tick(9999)
  assert.equal(loadGoogleSdk(page), loading)
  t.mock.timers.tick(1)
  await assert.rejects(loading, /loading failed/)
  cleaned(script, page.clear)
  t.mock.timers.tick(30000)
  assert.deepEqual(page.scripts, [script])
  script.remove()
  const other = await import("../src/features/auth/lib/googleSdk.js?late")
  await assert.rejects(other.loadGoogleSdk(page), /reload/)
  page.install()
  script.dispatchEvent(new Event("load"))
  assert.equal(await other.loadGoogleSdk(page), page.api)
  assert.equal(page.document.createElement.mock.callCount(), 1)
})

test("an existing GIS script is observed without duplicating it or touching other scripts", async t => {
  const page = setup(t)
  const unrelated = page.document.createElement("script")
  unrelated.src = source + "-other"
  const existing = page.document.createElement("script")
  existing.src = source + "?hl=ja"
  page.scripts.push(unrelated, existing)
  const loading = loadGoogleSdk(page)
  unrelated.dispatchEvent(new Event("error"))
  page.install()
  existing.dispatchEvent(new Event("load"))
  assert.equal(await loading, page.api)
  assert.deepEqual(page.scripts, [unrelated, existing])
  cleaned(existing, page.clear)
})

test("an external script is retained even on error and never replaced by the loader", async t => {
  const page = setup(t)
  const script = page.document.createElement("script")
  script.src = source
  page.scripts.push(script)
  const loading = loadGoogleSdk(page)
  script.dispatchEvent(new Event("error"))
  await assert.rejects(loading, /loading failed/)
  await assert.rejects(loadGoogleSdk(page), /reload/)
  cleaned(script, page.clear)
  assert.deepEqual(page.scripts, [script])
})
