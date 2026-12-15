import { z } from "zod"
import api from "../../../api/client.js"
import { ApiError } from "../../../api/errors.js"
import { createAccessToken, requireAccessToken } from "../lib/accessToken.js"
import { withCsrfToken } from "../lib/csrfToken.js"

const text = z.string().min(1)
const identity = {
  userId: z.number().int().positive(),
  email: text,
}
const activeUser = z.object({ ...identity, displayName: text, status: z.literal("ACTIVE") })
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
const tokenResult = z.object({
  accessToken: text,
  tokenType: z.literal("Bearer"),
  expiresIn: z.number().int().positive(),
  user: activeUser,
})

function readResult(response, schema, status, signal) {
  if (signal?.aborted) throw new ApiError("cancelled")
  const result = schema.safeParse(response.data)
  if (response.status !== status || !result.success) throw new ApiError("invalidResponse")
  return result.data
}

async function post(path, body, schema, signal, status = 200) {
  if (path === "/auth/refresh"
    ? body !== undefined
    : Object.values(body).some(value => typeof value !== "string")) {
    throw new ApiError("validation")
  }
  return withCsrfToken(signal, async ({ headerName, token }) => {
    const response = await api.post(path, body, { headers: { [headerName]: token }, signal })
    return readResult(response, schema, status, signal)
  })
}

export function getCsrfToken(signal) {
  return withCsrfToken(signal, csrf => csrf)
}

export function signup({ email, password, displayName }, signal) {
  return post("/auth/signup", { email, password, displayName }, signupResult, signal, 201)
}

export function verifyEmail({ email, password, code }, signal) {
  return post("/auth/verify-email", { email, password, code }, verificationResult, signal)
}

export function resendVerificationCode({ email, password }, signal) {
  return post("/auth/resend-verification-code", { email, password }, resendResult, signal)
}

export async function login({ email, password }, signal) {
  const startedAt = Date.now()
  const result = await post("/auth/login", { email, password }, tokenResult, signal)
  return { candidate: createAccessToken(result, startedAt), user: result.user }
}

export async function refresh(signal) {
  const startedAt = Date.now()
  const result = await post("/auth/refresh", undefined, tokenResult, signal)
  const candidate = createAccessToken(result, startedAt)
  if (signal?.aborted) throw new ApiError("cancelled")
  return { candidate, user: result.user }
}

export async function getMe(token, signal) {
  const response = await api.get("/auth/me", { bearer: requireAccessToken(token), signal })
  return readResult(response, activeUser, 200, signal)
}
