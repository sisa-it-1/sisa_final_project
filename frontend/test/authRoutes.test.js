import assert from "node:assert/strict"
import { existsSync, readFileSync } from "node:fs"
import { registerHooks } from "node:module"
import { test } from "node:test"
import { createElement as h } from "react"
import { renderToStaticMarkup } from "react-dom/server"
import { MemoryRouter, Route, Routes } from "react-router"
import { createInstance } from "i18next"
import { I18nextProvider } from "react-i18next"
import { transformWithOxc } from "vite"
import * as tokens from "../src/features/auth/lib/accessToken.js"
import ja from "../src/i18n/locales/ja/common.json" with { type: "json" }
import ko from "../src/i18n/locales/ko/common.json" with { type: "json" }

// Compile only the JSX used in this isolated server-rendering test. No Vite server.
const src = new URL("../src/", import.meta.url)
const compiled = new Map()
for (const path of [
  "features/auth/context/AuthProvider.jsx", "app/router/GuestRoute.jsx", "app/router/ProtectedRoute.jsx",
  "components/common/LoadingState.jsx", "components/common/ErrorState.jsx", "components/ui/button.jsx",
]) {
  const url = new URL(path, src)
  const { code } = await transformWithOxc(readFileSync(url, "utf8"), path, { jsx: { runtime: "automatic" } })
  compiled.set(url.href, code)
}
const hooks = registerHooks({
  resolve(specifier, context, next) {
    if (context.parentURL?.startsWith(src.href) && (specifier.startsWith("@/") || specifier.startsWith("."))) {
      const url = specifier.startsWith("@/") ? new URL(specifier.slice(2), src) : new URL(specifier, context.parentURL)
      for (const ext of [".jsx", ".js"]) {
        if (existsSync(new URL(url.href + ext))) return { shortCircuit: true, url: url.href + ext }
      }
    }
    return next(specifier, context)
  },
  load(url, context, next) {
    if (compiled.has(url)) return { shortCircuit: true, format: "module", source: compiled.get(url) }
    return next(url, context)
  },
})
const { AuthProvider } = await import("../src/features/auth/context/AuthProvider.jsx")
const { GuestRoute } = await import("../src/app/router/GuestRoute.jsx")
const { ProtectedRoute } = await import("../src/app/router/ProtectedRoute.jsx")
hooks.deregister()

const i18n = createInstance()
await i18n.init({ lng: "ko", resources: { ko: { translation: ko }, ja: { translation: ja } } })

function render(guard, snapshot) {
  const owner = { getSnapshot: () => snapshot, subscribe: () => () => {} }
  const routes = h(Routes, null, h(Route, { element: h(guard) }, h(Route, { index: true, element: "content" })))
  return renderToStaticMarkup(h(I18nextProvider, { i18n },
    h(MemoryRouter, null, h(AuthProvider, { owner }, routes))))
}

for (const guard of [ProtectedRoute, GuestRoute]) {
  test(`${guard.name} loads without exposing content during restoration`, () => {
    const html = render(guard, { status: "initializing" })
    assert.ok(html.includes(ko.auth.restoring))
    assert.ok(!html.includes("content<"))
  })

  test(`${guard.name} waits for renewal of an expired token`, () => {
    const html = render(guard, { status: "authenticated", user: { status: "ACTIVE" }, expiresAt: 1 })
    assert.ok(html.includes(ko.auth.renewing))
  })
}

test("anonymous and authenticating users retain the guest outlet only", () => {
  assert.equal(render(GuestRoute, { status: "anonymous" }), "content")
  assert.equal(render(GuestRoute, { status: "authenticating" }), "content")
  assert.equal(render(ProtectedRoute, { status: "anonymous" }), "")
  assert.ok(render(ProtectedRoute, { status: "authenticating" }).includes(ko.auth.checking))
})

test("verified active users see protected content throughout valid renewal", t => {
  const candidate = tokens.createAccessToken({
    accessToken: "test.access.value", tokenType: "Bearer", expiresIn: 60,
  }, Date.now())
  tokens.setAccessToken(candidate)
  t.after(tokens.clearAccessToken)
  const snapshot = { status: "authenticated", user: { status: "ACTIVE" }, expiresAt: candidate.expiresAt }
  assert.equal(render(ProtectedRoute, snapshot), "content")
  assert.equal(render(GuestRoute, snapshot), "")
  assert.equal(render(ProtectedRoute, { ...snapshot, status: "refreshing" }), "content")
  assert.ok(render(GuestRoute, { ...snapshot, status: "refreshing" }).includes(ko.auth.renewing))
})

test("persistent uncertainty hides guest forms without suggesting another login", () => {
  const html = render(GuestRoute, { status: "unavailable", notice: "auth.uncertain" })
  assert.ok(html.includes(ko.auth.uncertain))
  assert.ok(!html.includes(ko.auth.expired))
})

test("Japanese and Korean include all authentication states", () => {
  assert.deepEqual(Object.keys(ja.auth).sort(), Object.keys(ko.auth).sort())
  for (const key of ["checking", "restoring", "renewing", "expired", "restoreFailed", "renewFailed", "changed",
    "unavailable", "uncertain", "origin", "disabled", "required"]) {
    assert.ok(ja.auth[key]?.trim())
    assert.ok(ko.auth[key]?.trim())
  }
})

for (const guard of [ProtectedRoute, GuestRoute]) {
  test(`${guard.name} waits without rendering its outlet during logout`, () => {
    const html = render(guard, { status: "loggingOut", user: null })
    assert.ok(html.includes(ko.auth.checking))
    assert.ok(!html.includes("content<"))
  })
}
