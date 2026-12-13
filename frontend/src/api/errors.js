import axios from "axios"

export class ApiError extends Error {
  constructor(kind, { status = null, code = null, fieldErrors = [], retryAfterSeconds = null } = {}) {
    super(`API request failed (${kind})`)
    this.name = "ApiError"
    this.kind = kind
    this.status = status
    this.code = code
    this.fieldErrors = fieldErrors
    this.retryAfterSeconds = retryAfterSeconds
  }
}

function httpKind(status, code) {
  if (status === 400 && code === "COMMON_VALIDATION_FAILED") return "validation"
  if (status === 401) return "authentication"
  if (status === 403) return "forbidden"
  if (status === 429) return "rateLimit"
  return "http"
}

function retryDelay(value) {
  if (typeof value !== "string" && typeof value !== "number") return null
  const text = String(value).trim()
  if (!/^\d+$/.test(text)) return null

  const seconds = Number(text)
  return Number.isSafeInteger(seconds) && seconds > 0 ? seconds : null
}

function validationFields(errors) {
  if (!Array.isArray(errors)) return []

  // The backend only reports "Invalid value.". Never pass server text to the UI.
  return errors
    .filter(item =>
      typeof item?.field === "string" && item.field.trim() &&
      typeof item.message === "string" && item.message.trim()
    )
    .map(({ field }) => ({ field }))
}

export function normalizeApiError(error) {
  if (error instanceof ApiError) return error
  if (axios.isCancel(error) || error?.name === "AbortError") return new ApiError("cancelled")
  if (!axios.isAxiosError(error)) return new ApiError("unknown")

  if (error.response) {
    const { status, data, headers } = error.response
    const code = typeof data?.code === "string" && /^[A-Z][A-Z0-9_]{0,99}$/.test(data.code)
      ? data.code
      : null
    const kind = httpKind(status, code)
    return new ApiError(kind, {
      status,
      code,
      fieldErrors: kind === "validation" ? validationFields(data?.errors) : [],
      retryAfterSeconds: status === 429
        ? retryDelay(headers?.["retry-after"] ?? headers?.["Retry-After"])
        : null,
    })
  }

  if (error.code === "ERR_CANCELED") return new ApiError("cancelled")
  if (error.code === "ETIMEDOUT" || error.code === "ECONNABORTED") return new ApiError("timeout")
  if (error.code === "ERR_NETWORK" || error.request) return new ApiError("network")
  return new ApiError("unknown")
}
