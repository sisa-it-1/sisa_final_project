import assert from "node:assert/strict"
import { origin, setup, user } from "./authOwnerFixture.js"

export const enabled = {
  AUTH_ORIGIN: origin,
  VITE_GOOGLE_AUTH_ENABLED: "true",
  VITE_GOOGLE_CLIENT_ID: "synthetic.apps.googleusercontent.com",
}
export const input = { credential: "synthetic.google.credential" }
export const result = {
  accessToken: "application.access.value", tokenType: "Bearer", expiresIn: 120,
  user, scope: "ACCOUNT", tenantId: null,
}
export const challenge = { nonce: "A".repeat(43), expiresIn: 30 }
export const preparation = ["csrf", "google/challenge"]

export function install(browser) {
  const { document } = browser
  class Div {
    ownerDocument = document
    isConnected = true
    children = []
    hasAttribute(name) { return name === "data-google-button" }
    hasChildNodes() { return this.children.length > 0 }
    appendChild(child) {
      child.parentNode = this
      this.children.push(child)
    }
    remove() {
      this.isConnected = false
      this.parentNode.children.splice(this.parentNode.children.indexOf(this), 1)
      this.parentNode = null
    }
  }
  browser.HTMLDivElement = Div
  browser.performance = { now: () => Date.now() }
  document.scripts = []
  document.head = { appendChild: script => document.scripts.push(script) }
  document.createElement = tag => {
    if (tag === "div") return new Div()
    assert.equal(tag, "script")
    return Object.assign(new EventTarget(), { remove: () => document.scripts.pop() })
  }
  const gis = {
    configs: [], buttons: [],
    initialize(config) { gis.configs.push(config) },
    renderButton(element, options) { gis.buttons.push({ element, options }) },
  }
  browser.google = { accounts: { id: gis } }
  return gis
}

export function fixture(t, initial = null) {
  const env = setup(t, initial)
  env.gis = install(env.browser)
  env.replies["google/challenge"] = () => Response.json(challenge)
  env.replies["google/login"] = () => Response.json(result)
  const locks = env.browser.navigator.locks
  const request = locks.request.bind(locks)
  env.googleHeld = false
  env.order = []
  locks.request = async (name, options, work) => {
    env.order.push(name)
    if (name === "tsunagu-work.auth") return request(name, options, async () => {
      if (env.beforeWork) await env.beforeWork()
      return work()
    })
    assert.equal(name, "tsunagu-work.google.attempt")
    assert.deepEqual(options, { mode: "exclusive", ifAvailable: true })
    await env.beforeGoogleGrant?.()
    if (env.googleHeld) return work(null)
    env.googleHeld = true
    try {
      return await work({ name, mode: "exclusive" })
    } finally {
      env.googleHeld = false
    }
  }
  return env
}

export async function openGuest(env, browser = env.browser) {
  const owner = env.open({ env: enabled, browser })
  await owner.initialize()
  assert.equal(owner.getSnapshot().status, "anonymous")
  return owner
}
