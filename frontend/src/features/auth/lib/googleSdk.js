import { getGoogleAuthConfig } from "./googleAuthConfig.js"

const source = "https://accounts.google.com/gsi/client"
const timeoutMs = 10000

function readApi(browser) {
  try {
    const api = browser.google?.accounts?.id
    if (typeof api?.initialize === "function" && typeof api.renderButton === "function") return api
  } catch {
    // Never propagate errors from a partially installed third-party API.
  }
  return null
}

export function loadGoogleSdk({ browser = globalThis, env } = {}) {
  if (!getGoogleAuthConfig({ browser, env }) || !browser.document) {
    return Promise.reject(new Error("Google authentication is disabled"))
  }

  // Keep one operation per document across module reloads. A null marker
  // prohibits another insertion, even if a timed-out script is detached.
  const document = browser.document
  const key = Symbol.for("tsunagu-work.googleSdk")
  if (document[key]) return document[key]
  const available = readApi(browser)
  if (available) return Promise.resolve(available)
  if (document[key] === null) return Promise.reject(new Error("Google SDK requires a page reload"))

  const { promise, resolve, reject } = Promise.withResolvers()
  let script
  let owned = false
  let timer

  function finish(api, retryable = false) {
    if (document[key] !== promise) return
    if (timer !== undefined) clearTimeout(timer)
    script?.removeEventListener("load", loaded)
    script?.removeEventListener("error", failed)
    document[key] = null
    if (retryable) {
      if (owned) script.remove()
      delete document[key]
    }
    if (api) resolve(api)
    else reject(new Error("Google SDK loading failed"))
  }

  function loaded() {
    finish(readApi(browser))
  }

  function failed() {
    finish(null, owned)
  }

  try {
    document[key] = promise
    // Also recognize externally inserted GIS scripts with locale parameters.
    script = Array.from(document.scripts).find(element => element.src.split(/[?#]/, 1)[0] === source)
    if (!script) {
      script = document.createElement("script")
      owned = true
      script.async = true
      script.src = source
    }
    script.addEventListener("load", loaded)
    script.addEventListener("error", failed)
    // Bound the wait on slow networks. Timeout cannot rule out late execution.
    timer = setTimeout(() => finish(null), timeoutMs)
    if (owned) document.head.appendChild(script)
  } catch {
    if (document[key] !== promise) reject(new Error("Google SDK coordination unavailable"))
    else finish(null, !script || (owned && !script.isConnected))
  }
  return promise
}
