import { z } from "zod"
import api from "../../../api/client.js"
import { ApiError, normalizeApiError } from "../../../api/errors.js"
import { createAccessToken, requireAccessToken } from "../lib/accessToken.js"
import { withCsrfToken } from "../lib/csrfToken.js"

const text = z.string().min(1)
const tenantIdSchema = z.string().regex(/^[1-9]\d{0,18}$/)

const identity = {
  userId: z.number().int().positive(),
  email: text,
}

const activeUser = z.object({
  ...identity,
  displayName: text,
  status: z.literal("ACTIVE"),
})

const signupResult = z.object({
  ...identity,
  displayName: text,
  status: z.literal("PENDING"),
  verificationDeliveryStatus: z.enum(["SENT", "NOT_SENT", "NOT_CONFIRMED"]),
})

const verificationResult = z.object({
  ...identity,
  status: z.literal("ACTIVE"),
  emailVerifiedAt: z.iso.datetime({ local: true }).refine(value => !value.endsWith("Z")),
})

const resendResult = z.object({
  ...identity,
  status: z.literal("PENDING"),
  verificationDeliveryStatus: z.enum(["SENT", "NOT_CONFIRMED"]),
})

const contextFields = {
  scope: z.enum(["ACCOUNT", "TENANT"]),
  tenantId: tenantIdSchema.nullable(),
}

function validContext(value) {
  return (
    (value.scope === "ACCOUNT" && value.tenantId === null) ||
    (value.scope === "TENANT" && value.tenantId !== null)
  )
}

const contextResult = z.object({
  accessToken: text,
  tokenType: z.literal("Bearer"),
  expiresIn: z.number().int().positive(),
  user: activeUser,
  ...contextFields,
}).refine(validContext)

const tokenResult = z.object({
  accessToken: text,
  tokenType: z.literal("Bearer"),
  expiresIn: z.number().int().positive(),
  user: activeUser,
  scope: z.enum(["ACCOUNT", "TENANT"]).optional(),
  tenantId: tenantIdSchema.nullable().optional(),
}).refine(value => {
  if (value.scope === undefined && value.tenantId === undefined) return true
  if (value.scope === "ACCOUNT") return value.tenantId === null
  if (value.scope === "TENANT") return value.tenantId !== undefined && value.tenantId !== null
  return false
})

function readResult(response, schema, status, signal) {
  if (signal?.aborted) throw new ApiError("cancelled")

  const result = schema.safeParse(response.data)

  if (response.status !== status || !result.success) {
    throw new ApiError("invalidResponse")
  }

  return result.data
}

async function post(path, body, schema, signal, status, beforePost) {
  if (
    path === "/auth/refresh" || path === "/auth/logout"
      ? body !== undefined
      : Object.values(body).some(value => typeof value !== "string")
  ) {
    throw new ApiError("validation")
  }

  return withCsrfToken(signal, async ({ headerName, token }) => {
    beforePost?.()

    const response = await api.post(path, body, {
      headers: { [headerName]: token },
      signal,
    })

    return readResult(response, schema, status, signal)
  })
}

function sessionContext(result) {
  return {
    scope: result.scope ?? "ACCOUNT",
    tenantId: result.tenantId ?? null,
  }
}

export function getCsrfToken(signal) {
  return withCsrfToken(signal, csrf => csrf)
}

export function signup({ email, password, displayName }, signal, beforePost) {
  return post(
    "/auth/signup",
    { email, password, displayName },
    signupResult,
    signal,
    201,
    beforePost,
  )
}

export function verifyEmail({ email, password, code }, signal, beforePost) {
  return post(
    "/auth/verify-email",
    { email, password, code },
    verificationResult,
    signal,
    200,
    beforePost,
  )
}

export function resendVerificationCode({ email, password }, signal, beforePost) {
  return post(
    "/auth/resend-verification-code",
    { email, password },
    resendResult,
    signal,
    200,
    beforePost,
  )
}

export async function login({ email, password }, signal, beforePost) {
  const startedAt = Date.now()

  const result = await post(
    "/auth/login",
    { email, password },
    tokenResult,
    signal,
    200,
    beforePost,
  )

  return {
    candidate: createAccessToken(result, startedAt),
    user: result.user,
    ...sessionContext(result),
  }
}

export async function refresh(signal, beforePost) {
  const startedAt = Date.now()

  const result = await post(
    "/auth/refresh",
    undefined,
    tokenResult,
    signal,
    200,
    beforePost,
  )

  const candidate = createAccessToken(result, startedAt)

  if (signal?.aborted) throw new ApiError("cancelled")

  return {
    candidate,
    user: result.user,
    ...sessionContext(result),
  }
}

export async function logout(signal, beforePost) {
  try {
    // The Fetch adapter reads an empty response as the empty string.
    await post(
      "/auth/logout",
      undefined,
      z.literal(""),
      signal,
      204,
      beforePost,
    )
  } catch (error) {
    throw normalizeApiError(error)
  }
}

export async function getMe(token, signal) {
  const response = await api.get("/auth/me", {
    bearer: requireAccessToken(token),
    signal,
  })

  return readResult(response, activeUser, 200, signal)
}

async function contextRequest(method, body, signal, beforePost) {
  const startedAt = Date.now()

  return withCsrfToken(signal, async ({ headerName, token }) => {
    beforePost?.()

    const config = {
      headers: { [headerName]: token },
      signal,
    }

    const response = method === "POST"
      ? await api.post("/auth/tenant-context", body, config)
      : await api.delete("/auth/tenant-context", config)

    const result = readResult(response, contextResult, 200, signal)
    const candidate = createAccessToken(result, startedAt)

    if (signal?.aborted) throw new ApiError("cancelled")

    return {
      candidate,
      user: result.user,
      scope: result.scope,
      tenantId: result.tenantId,
    }
  })
}

export async function switchTenant(tenantId, signal, beforePost) {
  if (
    typeof tenantId !== "string" ||
    !tenantIdSchema.safeParse(tenantId).success
  ) {
    throw new ApiError("validation")
  }

  return contextRequest(
    "POST",
    { tenantId },
    signal,
    beforePost,
  )
}

export async function clearTenantContext(signal, beforePost) {
  return contextRequest("DELETE", undefined, signal, beforePost)
}
