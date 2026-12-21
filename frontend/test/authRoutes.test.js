import assert from "node:assert/strict"
import { existsSync, readFileSync } from "node:fs"
import { registerHooks } from "node:module"
import { test } from "node:test"
import { createElement as h } from "react"
import { renderToStaticMarkup } from "react-dom/server"
import { createMemoryRouter, MemoryRouter, Route, RouterProvider, Routes } from "react-router"
import { createInstance } from "i18next"
import { I18nextProvider } from "react-i18next"
import { transformWithOxc } from "vite"
import * as tokens from "../src/features/auth/lib/accessToken.js"
import { loginRedirectState } from "../src/features/auth/lib/logoutPresentation.js"
import ja from "../src/i18n/locales/ja/common.json" with { type: "json" }
import ko from "../src/i18n/locales/ko/common.json" with { type: "json" }
import jaErrors from "../src/i18n/locales/ja/errors.json" with { type: "json" }
import koErrors from "../src/i18n/locales/ko/errors.json" with { type: "json" }
import jaLanding from "../src/i18n/locales/ja/landing.json" with { type: "json" }
import koLanding from "../src/i18n/locales/ko/landing.json" with { type: "json" }
import jaReports from "../src/i18n/locales/ja/reports.json" with { type: "json" }
import koReports from "../src/i18n/locales/ko/reports.json" with { type: "json" }

// Compile only the JSX used in this isolated server-rendering test. No Vite server.
const src = new URL("../src/", import.meta.url)
const compiled = new Map()
for (const path of [
  "features/auth/components/GoogleAuthSection.jsx", "features/auth/components/SignupForm.jsx",
  "pages/SignupPage.jsx", "pages/VerifyEmailPage.jsx", "features/auth/components/VerifyEmailForm.jsx",
  "features/auth/context/AuthProvider.jsx", "app/router/GuestRoute.jsx", "app/router/ProtectedRoute.jsx",
  "components/common/LoadingState.jsx", "components/common/ErrorState.jsx", "components/ui/button.jsx",
  "features/auth/components/LogoutButton.jsx", "features/auth/components/LoginForm.jsx",
  "features/auth/components/PasswordInput.jsx", "components/layout/AppSidebar.jsx",
  "components/layout/MobileNavigation.jsx", "components/layout/AppNavigation.jsx",
  "components/layout/AuthLayout.jsx", "pages/LoginPage.jsx", "components/common/FieldError.jsx",
  "components/common/FormField.jsx", "components/ui/card.jsx", "components/ui/input.jsx", "components/ui/label.jsx",
  "pages/HomePage.jsx", "features/landing/LandingPreviews.jsx", "components/layout/PublicLayout.jsx",
  "components/layout/BrandLogo.jsx", "components/common/LanguageSwitcher.jsx",
  "features/auth/components/AuthBlockedState.jsx",
]) {
  const url = new URL(path, src)
  const { code } = await transformWithOxc(readFileSync(url, "utf8"), path, { jsx: { runtime: "automatic" } })
  compiled.set(url.href, code)
}
const hooks = registerHooks({
  resolve(specifier, context, next) {
    // LoginForm imports the browser bootstrap through formErrors. SSR supplies its own provider.
    if (context.parentURL === new URL("lib/formErrors.js", src).href && specifier === "../i18n/index.js") {
      return next("i18next", context)
    }
    if (context.parentURL === new URL("components/common/LanguageSwitcher.jsx", src).href && specifier === "@/i18n") {
      return { shortCircuit: true, url: 'data:text/javascript,export const languages = ["ja", "ko"]' }
    }
    if (context.parentURL?.startsWith(src.href) && (specifier.startsWith("@/") || specifier.startsWith("."))) {
      const url = specifier.startsWith("@/") ? new URL(specifier.slice(2), src) : new URL(specifier, context.parentURL)
      if (url.pathname.endsWith(".css")) return { shortCircuit: true, url: url.href }
      for (const ext of [".jsx", ".js"]) {
        if (existsSync(new URL(url.href + ext))) return { shortCircuit: true, url: url.href + ext }
      }
    }
    return next(specifier, context)
  },
  load(url, context, next) {
    if (url === new URL("features/landing/landing.css", src).href) {
      return { shortCircuit: true, format: "module", source: "" }
    }
    if (compiled.has(url)) return { shortCircuit: true, format: "module", source: compiled.get(url) }
    return next(url, context)
  },
})
const { AuthProvider } = await import("../src/features/auth/context/AuthProvider.jsx")
const { GuestRoute } = await import("../src/app/router/GuestRoute.jsx")
const { ProtectedRoute } = await import("../src/app/router/ProtectedRoute.jsx")
const { LogoutButton } = await import("../src/features/auth/components/LogoutButton.jsx")
const { AppSidebar } = await import("../src/components/layout/AppSidebar.jsx")
const { MobileNavigation } = await import("../src/components/layout/MobileNavigation.jsx")
const { default: LoginPage } = await import("../src/pages/LoginPage.jsx")
const { default: SignupPage } = await import("../src/pages/SignupPage.jsx")
const { default: VerifyEmailPage } = await import("../src/pages/VerifyEmailPage.jsx")
const { default: HomePage } = await import("../src/pages/HomePage.jsx")
const { PublicLayout } = await import("../src/components/layout/PublicLayout.jsx")
const { useGoogleAuth } = await import("../src/features/auth/hooks/useGoogleAuth.js")
hooks.deregister()

const i18n = createInstance()
await i18n.init({ lng: "ko", resources: {
  ko: { translation: { ...ko, ...koLanding, ...koReports, errors: koErrors } },
  ja: { translation: { ...ja, ...jaLanding, ...jaReports, errors: jaErrors } },
} })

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
    assert.ok(html.includes(ko.auth.loggingOut))
    assert.equal(html.match(/role="status"/g)?.length, 1)
    if (guard === ProtectedRoute) assert.match(html, /<main[^>]*><h1/)
    assert.ok(!html.includes("content<"))
  })
}

function renderPage(element, snapshot, language = "ko", state = null, pathname = "/login") {
  const owner = { getSnapshot: () => snapshot, subscribe: () => () => {} }
  const router = createMemoryRouter([{ path: "*", element }], {
    initialEntries: [{ pathname, state }],
  })
  try {
    return renderToStaticMarkup(h(I18nextProvider, { i18n: i18n.cloneInstance({ lng: language }) },
      h(AuthProvider, { owner }, h(RouterProvider, { router }))))
  } finally {
    router.dispose()
  }
}

for (const [language, locale, errors] of [["ja", ja, jaErrors], ["ko", ko, koErrors]]) {
  test(`${language} logout is a labelled button with a decorative icon and disabled progress`, () => {
    const html = renderPage(h(LogoutButton), { status: "authenticated" }, language)
    assert.match(html, /^<button [^>]*type="button"/)
    assert.ok(html.includes("min-h-11") && html.includes("whitespace-normal"))
    assert.match(html, /<svg [^>]*aria-hidden="true"/)
    assert.ok(html.includes(">" + locale.auth.logout + "<"))
    assert.doesNotMatch(html, /href=|disabled=""|aria-label=/)
    const pending = renderPage(h(LogoutButton), { status: "loggingOut" }, language)
    assert.match(pending, /disabled=""/)
    assert.ok(pending.includes(locale.auth.loggingOut))
  })

  test(`${language} logout messages resolve including nested errors and waiting time`, () => {
    for (const name of ["logout", "loggingOut", "loggedOut", "logoutFailed", "logoutNotSent",
      "logoutUnconfirmed", "logoutWait", "sessionEndedElsewhere"]) {
      assert.ok(locale.auth[name]?.trim())
      const message = i18n.t("auth." + name, { lng: language, seconds: 31 })
      assert.doesNotMatch(message, /\$t\(|\{\{|^auth\./)
      if (name === "logoutWait") assert.ok(message.includes("31"))
      if (name === "logoutUnconfirmed") assert.ok(message.includes(errors.auth.logoutOperationFailed))
    }
  })

  test(`${language} login prioritizes logout feedback and retains the form and guest links`, () => {
    for (const name of ["loggedOut", "logoutFailed", "logoutNotSent", "sessionEndedElsewhere"]) {
      const snapshot = { status: "anonymous", logoutNotice: "auth." + name }
      assert.equal(loginRedirectState(snapshot), null)
      const html = renderPage(h(LoginPage), snapshot, language, { loginRequired: true })
      assert.ok(html.includes(locale.auth[name]))
      assert.ok(!html.includes(locale.auth.required) && !html.includes(locale.auth.expired))
      assert.match(html, /role="status"[^>]*tabindex="-1"/i)
      assert.match(html, /<form/)
      assert.match(html, /href="\/signup"/)
      assert.match(html, /href="\/verify-email"/)
    }
  })

  test(`${language} rate limit guidance avoids a logout retry suggestion`, () => {
    const html = renderPage(h(LoginPage), {
      status: "anonymous", logoutNotice: "auth.logoutFailed", seconds: 45, detail: "errors.auth.rateLimitExceeded",
    }, language)
    assert.ok(html.includes(i18n.t("auth.logoutWait", { lng: language, seconds: 45 })))
    assert.ok(!html.includes(locale.auth.loggedOut))
    assert.ok(!html.includes(errors.auth.rateLimitExceeded))
    assert.ok(!html.includes(i18n.t("signup.wait", { lng: language, seconds: 45 })))
  })
}

test("ordinary guest access still requests login and prior loss guidance remains available", () => {
  const state = loginRedirectState({ status: "anonymous" })
  assert.deepEqual(state, { loginRequired: true })
  assert.ok(renderPage(h(LoginPage), { status: "anonymous" }, "ko", state).includes(ko.auth.required))
  for (const name of ["expired", "restoreFailed", "renewFailed", "changed"]) {
    const html = renderPage(h(LoginPage), { status: "anonymous", notice: "auth." + name }, "ko", state)
    assert.ok(html.includes(ko.auth[name]) && !html.includes(ko.auth.required))
  }
})

test("unconfirmed logout hides guest and protected outlets with administrator guidance", () => {
  const snapshot = { status: "unavailable", notice: "auth.uncertain", logoutNotice: "auth.logoutUnconfirmed" }
  const html = render(GuestRoute, snapshot)
  assert.ok(html.includes(koErrors.auth.logoutOperationFailed))
  assert.ok(html.includes(ko.auth.uncertain))
  assert.doesNotMatch(html, /content<|<button|<form/)
  assert.equal(render(ProtectedRoute, snapshot), "")
})

test("remote logout pending retires both outlets without a success claim", () => {
  for (const guard of [GuestRoute, ProtectedRoute]) {
    const html = render(guard, { status: "loggingOut", logoutNotice: "auth.sessionEndedElsewhere" })
    assert.ok(html.includes(ko.auth.sessionEndedElsewhere))
    assert.ok(!html.includes(ko.auth.loggedOut) && !html.includes("content<"))
  }
})

const navigation = [{ to: "/app", labelKey: "account.title", end: true }]

test("sidebar keeps the logout action outside the scrollable navigation links", () => {
  const html = renderPage(h(AppSidebar, { brand: "Brand", navigation }), { status: "authenticated" })
  assert.match(html, /^<aside[^>]*lg:flex/)
  assert.match(html, /overflow-y-auto.*<nav.*href="\/app".*<\/nav>.*border-t.*<button/)
  assert.equal(html.match(/<a /g)?.length, 1)
  assert.ok(html.includes(ko.auth.logout) && html.includes(ko.account.title))
  assert.doesNotMatch(html, /<main|href="\/logout"/)
})

test("mobile trigger is labelled and the portal source mounts the shared action after navigation", () => {
  const html = renderPage(h(MobileNavigation, { navigation }), { status: "authenticated" })
  assert.ok(html.includes(ko.layout.openMenu))
  // A closed Radix portal does not render its contents on the server.
  const source = readFileSync(new URL("components/layout/MobileNavigation.jsx", src), "utf8")
  assert.match(source, /<Dialog\.Content[\s\S]*<AppNavigation[\s\S]*<LogoutButton \/>[\s\S]*<\/Dialog\.Content>/)
  assert.doesNotMatch(source, /signOut|authApi/)
})

for (const [language, locale] of [["ja", ja], ["ko", ko]]) {
  test(`${language} Google preparation follows both local forms without starting GIS`, () => {
    const google = { getSnapshot: () => ({ enabled: true, status: "idle" }) }
    const guest = { status: "anonymous", google }
    for (const [Page, action] of [[LoginPage, "login"], [SignupPage, "signup"]]) {
      const html = renderPage(h(Page), guest, language)
      const [form, after] = html.split("</form>")
      assert.ok(form.includes('type="submit"') && !form.includes(locale.googleAuth[action]))
      assert.ok(after.includes(locale.googleAuth.or))
      assert.match(after, /<button [^>]*type="button"/)
      assert.ok(after.includes(locale.googleAuth[action]))
      assert.ok(!html.includes("data-google-button"))
      for (const lifecycle of [null, { getSnapshot: () => ({ enabled: false, status: "idle" }) }]) {
        const hidden = renderPage(h(Page), { ...guest, google: lifecycle }, language)
        assert.ok(!hidden.includes(locale.googleAuth[action]) && !hidden.includes(locale.googleAuth.or))
      }
    }
    const verification = renderPage(h(VerifyEmailPage), guest, language)
    assert.ok(verification.includes(locale.verifyEmail.resendTitle))
    assert.ok(!verification.includes(locale.googleAuth.signup))
  })

  test(`${language} ready host, submission, conflict and reload render distinct guest markup`, () => {
    function page(status, owner = "anonymous", error = null) {
      const google = { getSnapshot: () => ({ status, enabled: true, reloadRequired: !!error, error }) }
      return renderPage(h(LoginPage), { status: owner, google }, language)
    }
    const ready = page("ready")
    assert.match(ready, /<div data-google-button[^>]*><\/div>/)
    assert.ok(ready.includes(locale.googleAuth.cancel))
    assert.doesNotMatch(ready, /<button [^>]*type="submit"[^>]*disabled/)
    for (const status of ["submitting", "settling"]) {
      const html = page(status, "authenticating")
      assert.ok(html.includes(locale.googleAuth[status]) && !html.includes("data-google-button"))
      assert.match(html, /<button [^>]*type="submit"[^>]*disabled/)
      assert.equal(html.includes(locale.googleAuth.cancel + "<"), status === "submitting")
    }
    const failure = page("failed", "anonymous", { code: "AUTH_EMAIL_ALREADY_EXISTS" })
    assert.ok(failure.includes(locale.googleAuth.existingEmail))
    assert.ok(failure.includes(locale.googleAuth.reloadRequired))
    assert.ok(!failure.includes(locale.googleAuth.login))
    assert.equal(failure.match(/role="alert"/g).length, 1)
  })
}

test("leaving signup entry disconnects the Google view even with a ready snapshot", () => {
  function SignupStage({ delivery }) {
    const { section } = useGoogleAuth(!delivery)
    return section.view?.ready ? "ready" : "hidden"
  }
  const snapshot = { status: "anonymous", google: { getSnapshot: () => ({ status: "ready", enabled: true }) } }
  assert.equal(renderPage(h(SignupStage, { delivery: null }), snapshot), "ready")
  assert.equal(renderPage(h(SignupStage, { delivery: "SENT" }), snapshot), "hidden")
})

function renderHome(snapshot, language = "ja") {
  const routes = h(Routes, null, h(Route, { element: h(PublicLayout) },
    h(Route, { index: true, element: h(HomePage) })))
  return renderPage(routes, snapshot, language, null, "/")
}

for (const [language, { landing }] of [["ja", jaLanding], ["ko", koLanding]]) {
  test(`${language} landing page offers all guest routes and reaches its localized sections`, () => {
    const html = renderHome({ status: "anonymous" }, language)
    assert.equal(html.match(/<main\b/g)?.length, 1)
    for (const path of ["/login", "/signup", "/verify-email"]) {
      assert.ok(html.includes(`href="${path}"`), path)
    }
    assert.doesNotMatch(html, /href="\/app"/)
    for (const section of ["features", "workflow", "main-content"]) {
      assert.ok(html.includes(`href="#${section}"`))
      assert.ok(html.includes(`id="${section}"`))
    }
    for (const text of [landing.hero.lineOne, landing.hero.lineTwo, landing.nav.create,
      landing.features.translation.titleLead, landing.features.translation.titleEnd,
      landing.workflow.review.title, landing.closing.title]) {
      assert.ok(html.includes(text), text)
    }
    for (const [lang, source] of [["ja", jaLanding], ["ko", koLanding]]) {
      assert.ok(html.includes(`lang="${lang}">${source.landing.preview.instruction}</p>`))
    }
    const reportPreview = html.match(/<figure class="landing-translation-figure">([\s\S]*?)<\/figure>/)?.[1]
    assert.ok(reportPreview?.includes(landing.preview.reportTranslation))
    assert.ok(reportPreview.includes(`lang="ko">${koLanding.landing.preview.reportExample}</p>`))
    assert.ok(reportPreview.includes(`lang="ja">${jaLanding.landing.preview.reportExample}</p>`))
    assert.ok(reportPreview.indexOf('lang="ko"') < reportPreview.indexOf('lang="ja"'))
    assert.doesNotMatch(html, />health\.|>landing\./)
  })
}

test("landing page uses the service link for an active user, including during valid renewal", t => {
  const candidate = tokens.createAccessToken({
    accessToken: "test.access.value", tokenType: "Bearer", expiresIn: 60,
  }, Date.now())
  tokens.setAccessToken(candidate)
  t.after(tokens.clearAccessToken)
  for (const status of ["authenticated", "refreshing"]) {
    const html = renderHome({ status, user: { status: "ACTIVE" }, expiresAt: candidate.expiresAt })
    assert.equal(html.match(/href="\/app"/g)?.length, 3)
    assert.doesNotMatch(html, /href="\/(?:login|signup|verify-email)"|role="status"/)
  }
})

test("landing page preserves session restoration, renewal and unavailable notices", () => {
  for (const [snapshot, role, message] of [
    [{ status: "initializing" }, "status", ja.auth.restoring],
    [{ status: "refreshing" }, "status", ja.auth.renewing],
    [{ status: "authenticated", user: { status: "ACTIVE" }, expiresAt: 1 }, "status", ja.auth.renewing],
    [{ status: "loggingOut" }, "status", ja.auth.loggingOut],
    [{ status: "unavailable", notice: "auth.uncertain" }, "alert", ja.auth.uncertain],
  ]) {
    const html = renderHome(snapshot)
    assert.ok(html.includes(message), snapshot.status)
    assert.ok(html.includes(`role="${role}"`))
    assert.doesNotMatch(html, /href="\/(?:app|login|signup|verify-email)"/)
  }
})

test("public landing examples are isolated from business requests and health checks", () => {
  for (const path of ["pages/HomePage.jsx", "features/landing/LandingPreviews.jsx"]) {
    const source = readFileSync(new URL(path, src), "utf8")
    assert.doesNotMatch(source, /protectedApi|\/api\/|fetch\(|@tanstack\/react-query|HealthCheckCard/, path)
  }
})

// --- Recovery presentation ---

function flatKeys(value, prefix = "") {
  return Object.entries(value).flatMap(([key, item]) =>
    item && typeof item === "object" ? flatKeys(item, `${prefix}${key}.`) : [`${prefix}${key}`])
}

test("Japanese and Korean define the same nonempty recovery messages", () => {
  assert.deepEqual(flatKeys(ja.auth).sort(), flatKeys(ko.auth).sort())
  for (const key of ["title", "cause", "state", "explain", "action", "progress", "failed", "unavailable", "open"]) {
    assert.ok(ja.auth.recovery[key]?.trim() && ko.auth.recovery[key]?.trim(), key)
  }
  for (const key of ["recovered", "blockedTitle"]) assert.ok(ja.auth[key]?.trim() && ko.auth[key]?.trim())
  assert.equal(ja.auth.recovery.action, "セッションを安全に終了して再ログイン")
  assert.equal(ko.auth.recovery.action, "안전하게 세션 종료 후 다시 로그인")
})

for (const [language, messages, errors] of [["ja", ja, jaErrors], ["ko", ko, koErrors]]) {
  const { auth } = messages
  const recoverable = { status: "unavailable", notice: "auth.uncertain", recoverable: true }

  test(`${language} recoverable uncertainty explains the cause and offers one matching action`, () => {
    const html = renderPage(h(GuestRoute), recoverable, language)
    for (const text of [auth.recovery.title, auth.recovery.cause, auth.recovery.state, auth.recovery.explain]) {
      assert.ok(html.includes(text), text)
    }
    assert.equal(html.match(/<button\b/g)?.length, 1)
    assert.ok(html.includes(`>${auth.recovery.action}</button>`))
    assert.doesNotMatch(html, /<form|disabled=""|role="alert"/)
    // The administrator-only wording is reserved for states without a safe action.
    assert.ok(!html.includes(auth.uncertain) && !html.includes(auth.recovery.unavailable))
    assert.equal(html.match(/<h1\b/g)?.length, 1)
  })

  test(`${language} recovery progress disables the action and announces itself`, () => {
    const html = renderPage(h(GuestRoute), { ...recoverable, recovering: true }, language)
    assert.match(html, /<button[^>]*disabled=""/)
    assert.ok(html.includes(`role="status" class="sr-only">${auth.recovery.progress}<`))
    assert.ok(!html.includes(auth.recovery.failed))
  })

  test(`${language} recovery failure keeps the action with the server reason and wait time`, () => {
    let html = renderPage(h(GuestRoute), { ...recoverable, recoveryError: "errors.network" }, language)
    assert.match(html, /role="alert"/)
    assert.ok(html.includes(auth.recovery.failed) && html.includes(errors.network))
    assert.doesNotMatch(html, /disabled=""/)
    html = renderPage(h(GuestRoute), { ...recoverable, recoveryError: "errors.auth.rateLimitExceeded", seconds: 42 }, language)
    assert.ok(html.includes(auth.logoutWait.replace("{{seconds}}", "42")))
  })

  test(`${language} unrecoverable uncertainty shows no action and a realistic alternative`, () => {
    const html = renderPage(h(GuestRoute), { status: "unavailable", notice: "auth.uncertain" }, language)
    assert.ok(html.includes(auth.uncertain) && html.includes(auth.recovery.unavailable))
    assert.ok(html.includes(auth.blockedTitle))
    assert.doesNotMatch(html, /<button|<form/)
  })

  test(`${language} confirmed recovery leads to the login form with a success notice`, () => {
    const html = renderPage(h(LoginPage), { status: "anonymous", logoutNotice: "auth.recovered" }, language)
    assert.ok(html.includes(auth.recovered))
    assert.ok(html.includes("bg-success/10"))
    assert.match(html, /<form/)
  })
}

test("landing page links a recoverable uncertainty to the recovery screen only", () => {
  const html = renderHome({ status: "unavailable", notice: "auth.uncertain", recoverable: true })
  assert.ok(html.includes(ja.auth.recovery.cause) && !html.includes(ja.auth.uncertain))
  assert.ok(html.includes(`href="/login"`) && html.includes(ja.auth.recovery.open))
  assert.doesNotMatch(html, /href="\/(?:app|signup|verify-email)"/)
})
