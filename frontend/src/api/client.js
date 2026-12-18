import axios from "axios"
import { ApiError, normalizeApiError } from "./errors.js"

const policy = Object.freeze({
  baseURL: "/api",
  timeout: 10000,
  allowAbsoluteUrls: false,
  withXSRFToken: false,
  withCredentials: "same-origin",
  adapter: "fetch",
  fetchOptions: Object.freeze({ mode: "same-origin", redirect: "error" }),
})
export { policy as transportPolicy }
const accept = "application/json, application/problem+json"
const api = axios.create({ ...policy, headers: { Accept: accept } })

// Validate the path separately so ordinary query values can contain encoded URLs.
function isEndpoint(url) {
  if (typeof url !== "string" || !url.startsWith("/") || url.includes("#")) return false

  const [path] = url.split("?", 1)
  if (path.includes("//") || /%2f|%5c|%25/i.test(path)) return false

  try {
    const decoded = decodeURIComponent(path)
    if (/[\s\\?#;]/.test(decoded) || /\p{Cc}/u.test(decodeURIComponent(url))) return false
    const segments = decoded.split("/")
    return segments[1].toLowerCase() !== "api" && !segments.some(part => part === "." || part === "..")
  } catch {
    return false
  }
}

api.interceptors.request.use(config => {
  const { url, method, data, params, signal, headers, fetchOptions, bearer } = config
  if (
    !isEndpoint(url) || config.baseURL !== policy.baseURL ||
    config.allowAbsoluteUrls !== false || config.adapter !== "fetch" ||
    config.withXSRFToken !== false || config.withCredentials !== "same-origin" ||
    config.auth != null || headers.has("Authorization") ||
    fetchOptions?.mode !== "same-origin" || fetchOptions.redirect !== "error" ||
    Object.keys(fetchOptions).length !== 2
  ) {
    throw new ApiError("unknown")
  }

  // Rebuild after Axios merges per-request options. Never forward custom
  // transforms, serializers, fetch implementations or arbitrary auth headers.
  const outgoing = { Accept: accept }
  if (headers.has("X-XSRF-TOKEN")) {
    if (method !== "post" || !url.startsWith("/auth/")) throw new ApiError("unknown")
    outgoing["X-XSRF-TOKEN"] = headers.get("X-XSRF-TOKEN")
  }
  if (bearer != null) {
    const authenticatedEndpoint = (method === "get" && url === "/auth/me") ||
      (method === "post" && url === "/auth/tenant-context" && headers.has("X-XSRF-TOKEN"))
    if (
      !authenticatedEndpoint || params != null ||
      !Number.isSafeInteger(bearer.expiresAt) || bearer.expiresAt <= Date.now() ||
      typeof bearer.accessToken !== "string" || !/^[\w.-]+$/.test(bearer.accessToken)
    ) {
      throw new ApiError("authentication")
    }
    outgoing.Authorization = "Bearer " + bearer.accessToken
  }

  return {
    ...policy,
    url, method, data, params, signal,
    headers: outgoing,
    transformRequest: axios.defaults.transformRequest,
    transformResponse: axios.defaults.transformResponse,
    validateStatus: axios.defaults.validateStatus,
  }
})

api.interceptors.response.use(
  response => response,
  error => Promise.reject(normalizeApiError(error)),
)

export default api
