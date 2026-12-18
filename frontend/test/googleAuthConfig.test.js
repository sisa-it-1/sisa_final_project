import assert from "node:assert/strict"
import { test } from "node:test"
import viteConfig from "../vite.config.js"
import { getGoogleAuthConfig } from "../src/features/auth/lib/googleAuthConfig.js"

const dev = { command: "serve", mode: "development" }
function configuredOrigin(options) {
  return JSON.parse(viteConfig(options).define["import.meta.env.AUTH_ORIGIN"])
}

const origin = configuredOrigin(dev)
const browser = { location: { origin } }
const suffix = ".apps.googleusercontent.com"
const env = {
  AUTH_ORIGIN: origin,
  VITE_GOOGLE_AUTH_ENABLED: "true",
  VITE_GOOGLE_CLIENT_ID: "123-synthetic" + suffix,
}

test("configuration import and defaults need no browser or network", async t => {
  const fetch = t.mock.method(globalThis, "fetch", () => assert.fail("Unexpected request"))
  const module = await import("../src/features/auth/lib/googleAuthConfig.js?fresh")
  assert.equal(module.getGoogleAuthConfig(), null)
  assert.equal(module.getGoogleAuthConfig({ env }), null)
  assert.equal(module.getGoogleAuthConfig({ browser }), null)
  assert.equal(fetch.mock.callCount(), 0)
})

test("only the exact string true opts in with a plausible public client ID", () => {
  assert.equal(origin, "http://127.0.0.1:5174")
  assert.ok(getGoogleAuthConfig({ browser, env })?.clientId === env.VITE_GOOGLE_CLIENT_ID)
  for (const flag of [undefined, null, "false", "", "True", "TRUE", " true", "true ", "1", "yes", true, 1]) {
    assert.ok(getGoogleAuthConfig({ browser, env: { ...env, VITE_GOOGLE_AUTH_ENABLED: flag } }) === null)
  }
})

test("client ID syntax and length follow GoogleAuthProperties without trimming", () => {
  const longest = "A".repeat(255 - suffix.length) + suffix
  function accepts(clientId) {
    return getGoogleAuthConfig({ browser, env: { ...env, VITE_GOOGLE_CLIENT_ID: clientId } }) !== null
  }
  assert.ok(accepts(longest))
  for (const value of [
    undefined, null, 42, "", "  ", "invalid", suffix, "a" + longest,
    "https://example" + suffix, "a.b" + suffix, "a_b" + suffix, "x" + suffix + ".invalid",
    " x" + suffix, "x y" + suffix, "x\ty" + suffix, "x\0y" + suffix, "x" + suffix + "\n",
  ]) assert.equal(accepts(value), false)
})

test("builds, Preview and other modes inherit Vite's disabled authentication policy", () => {
  for (const options of [
    { command: "build", mode: "production" },
    { ...dev, command: "build" },
    { ...dev, isPreview: true },
    { ...dev, mode: "staging" },
  ]) {
    const config = { ...env, AUTH_ORIGIN: configuredOrigin(options) }
    assert.ok(getGoogleAuthConfig({ browser, env: config }) === null)
  }
})

test("missing, opaque or noncanonical deployment origins cannot authorize a browser", () => {
  for (const value of [undefined, null, "", "null", "invalid", origin + "/", origin + "/login"]) {
    const config = { ...env, AUTH_ORIGIN: value }
    assert.ok(getGoogleAuthConfig({ browser: { location: { origin: value } }, env: config }) === null)
  }
})

test("the browser must expose the exact trusted development origin", () => {
  for (const value of [
    "http://localhost:5174", "https://127.0.0.1:5174", "http://127.0.0.1:5173", "http://127.0.0.1:28080",
  ]) assert.ok(getGoogleAuthConfig({ browser: { location: { origin: value } }, env }) === null)
  const inaccessible = { get location() { throw new Error("Unavailable") } }
  assert.equal(getGoogleAuthConfig({ browser: inaccessible, env }), null)
})
