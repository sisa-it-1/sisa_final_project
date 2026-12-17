import api from "../../../api/client.js"
import { ApiError } from "../../../api/errors.js"

let busy = false

// Keep the first cookie issuance and its POST together. Reject overlaps
// instead of queuing credentials or sharing a request's AbortSignal.
export async function withCsrfToken(signal, send) {
  if (signal?.aborted) throw new ApiError("cancelled")
  if (busy) throw new ApiError("busy")

  busy = true
  try {
    const { status, data } = await api.get("/auth/csrf", { signal })
    if (signal?.aborted) throw new ApiError("cancelled")
    if (
      status !== 200 || data?.headerName !== "X-XSRF-TOKEN" || data.parameterName !== "_csrf" ||
      typeof data.token !== "string" || !/^[\w-]+={0,2}$/.test(data.token)
    ) {
      throw new ApiError("invalidResponse")
    }

    return await send({ headerName: data.headerName, parameterName: data.parameterName, token: data.token })
  } finally {
    busy = false
  }
}
