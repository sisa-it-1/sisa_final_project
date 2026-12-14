import axios from "axios"
import { normalizeApiError } from "./errors.js"

const baseURL = "/api"

const api = axios.create({
  baseURL,
  timeout: 10000,
  headers: { Accept: "application/json, application/problem+json" },
  allowAbsoluteUrls: false,
  withXSRFToken: false,
  adapter: "fetch",
  fetchOptions: { mode: "same-origin", redirect: "error" },
})

// Callers supply an endpoint such as /health, never a URL or the /api prefix.
function isEndpoint(url) {
  if (typeof url !== "string" || !url.startsWith("/") || url.includes("#")) return false

  const [path] = url.split("?", 1)
  if (/\s|\\|\/\/|%2f|%5c|%25/i.test(path)) return false

  const segments = decodeURIComponent(path).split("/")
  return segments[1] !== "api" && !segments.some(part => part === "." || part === "..")
}

api.interceptors.request.use(config => {
  if (config.baseURL !== baseURL || !isEndpoint(config.url)) {
    throw new Error("Invalid API endpoint")
  }
  return config
})

api.interceptors.response.use(
  response => response,
  error => Promise.reject(normalizeApiError(error)),
)

export default api
