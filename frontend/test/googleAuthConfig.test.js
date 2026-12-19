import assert from "node:assert/strict"
import { test } from "node:test"
import { getGoogleAuthConfig } from "../src/features/auth/lib/googleAuthConfig.js"
import { configuredOrigin, development, production, publicOrigin, setDockerNginxPort, setPublicOrigin } from "./authOriginFixture.js"

const origin = configuredOrigin(development)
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

test("a production build without an explicit origin leaves Google disabled", t => {
  setPublicOrigin(t, undefined)
  const config = { ...env, AUTH_ORIGIN: configuredOrigin(production) }
  assert.equal(config.AUTH_ORIGIN, null)
  assert.equal(getGoogleAuthConfig({ browser, env: config }), null)
})

test("the public origin is ignored by development, preview and other modes", t => {
  setPublicOrigin(t, publicOrigin)
  assert.equal(configuredOrigin(development), origin)
  for (const options of [
    { ...development, command: "build" },
    { ...production, mode: "staging" },
    { ...development, mode: "staging" },
    { ...development, mode: "production" },
    { ...development, isPreview: true },
    { ...development, mode: "production", isPreview: true },
  ]) {
    const config = { ...env, AUTH_ORIGIN: configuredOrigin(options) }
    assert.equal(config.AUTH_ORIGIN, null)
    assert.equal(getGoogleAuthConfig({ browser, env: config }), null)
  }
})

test("a production build accepts a canonical HTTPS origin with a non-default port", t => {
  const withPort = `${publicOrigin}:8443`
  setPublicOrigin(t, withPort)
  assert.equal(configuredOrigin(production), withPort)
})

test("Google configuration independently requires the exact production browser origin", t => {
  setPublicOrigin(t, publicOrigin)
  const config = { ...env, AUTH_ORIGIN: configuredOrigin(production) }
  assert.deepEqual(getGoogleAuthConfig({ browser: { location: { origin: publicOrigin } }, env: config }), {
    clientId: env.VITE_GOOGLE_CLIENT_ID,
  })
  for (const browserOrigin of ["http://app.example.test", "https://other.example.test", `${publicOrigin}:8443`]) {
    assert.equal(getGoogleAuthConfig({ browser: { location: { origin: browserOrigin } }, env: config }), null)
  }
})

test("Google uses the same canonical Docker origin as local authentication", t => {
  setDockerNginxPort(t, "38080")
  const AUTH_ORIGIN = configuredOrigin(development)
  assert.equal(AUTH_ORIGIN, "http://localhost:38080")
  const config = { ...env, AUTH_ORIGIN }
  assert.equal(getGoogleAuthConfig({ browser: { location: { origin: AUTH_ORIGIN } }, env: config })?.clientId, env.VITE_GOOGLE_CLIENT_ID)
  for (const browserOrigin of [origin, "http://127.0.0.1:38080", "http://localhost:28080", "http://localhost:25173"]) {
    assert.equal(getGoogleAuthConfig({ browser: { location: { origin: browserOrigin } }, env: config }), null)
  }
})

test("the Docker port has no effect on production, preview or other modes", t => {
  setDockerNginxPort(t, "38080")
  setPublicOrigin(t, publicOrigin)
  assert.equal(configuredOrigin(production), publicOrigin)
  assert.equal(configuredOrigin({ ...development, isPreview: true }), null)
  assert.equal(configuredOrigin({ ...development, mode: "staging" }), null)
})

for (const port of ["", "0", "028080", "65536", "80 ", "28080/path", "evil.test"]) {
  test(`Docker rejects invalid port ${JSON.stringify(port)}`, t => {
    setDockerNginxPort(t, port)
    assert.throws(() => configuredOrigin(development), /DOCKER_NGINX_PORT must be a decimal port/)
  })
}

test("Docker normalizes the default HTTP port", t => {
  setDockerNginxPort(t, "80")
  assert.equal(configuredOrigin(development), "http://localhost")
})

for (const [name, value] of [
  ["an empty value", ""], ["a bare host", "app.example.test"], ["HTTP", "http://app.example.test"],
  ["a wildcard", "https://*.example.test"], ["credentials", "https://user:fixture@app.example.test"],
  ["a path", `${publicOrigin}/login`], ["a query", `${publicOrigin}?x=1`],
  ["a fragment", `${publicOrigin}#login`], ["a trailing slash", `${publicOrigin}/`],
  ["comma-separated origins", `${publicOrigin},https://other.example.test`],
  ["a comma in the hostname", "https://app,other.example.test"],
  ["space-separated origins", `${publicOrigin} https://other.example.test`],
  ["surrounding whitespace", ` ${publicOrigin} `], ["an uppercase hostname", "https://APP.example.test"],
  ["an explicit default port", `${publicOrigin}:443`], ["an opaque URL", "file:///index.html"],
  ["a non-HTTPS URL with an HTTPS origin", `blob:${publicOrigin}/test`],
]) {
  test(`a production build rejects ${name}`, t => {
    setPublicOrigin(t, value)
    assert.throws(() => configuredOrigin(production), {
      message: "AUTH_PUBLIC_ORIGIN must be a single canonical HTTPS origin without a trailing slash",
    })
  })
}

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
