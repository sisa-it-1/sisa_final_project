import { z } from "zod"
import api from "../../../api/client.js"
import { ApiError, normalizeApiError } from "../../../api/errors.js"
import { createAccessToken, requireAccessToken } from "../lib/accessToken.js"
import { withCsrfToken } from "../lib/csrfToken.js"
import { takeGoogleRequest, validGoogleCredential } from "../lib/googleAuthLifecycle.js"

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
const googleChallengeResult = z.object({
  nonce: z.string().regex(/^[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]$/),
  expiresIn: z.number().int().min(1).max(300),
})

function readResult(response, schema, status, signal) {
  if (signal?.aborted) throw new ApiError("cancelled")
  const result = schema.safeParse(response.data)
  if (response.status !== status || !result.success) throw new ApiError("invalidResponse")
  return result.data
}

async function post(path, body, schema, signal, status, beforePost) {
  if (path === "/auth/refresh" || path === "/auth/logout" || path === "/auth/google/challenge"
    ? body !== undefined
    : Object.values(body).some(value => typeof value !== "string")) {
    throw new ApiError("validation")
  }
  return withCsrfToken(signal, async ({ headerName, token }) => {
    beforePost?.()
    const response = await api.post(path, body, { headers: { [headerName]: token }, signal })
    // Axios can parse JSON-looking text from a non-JSON response. Such a
    // response cannot establish that the Google login issued a session.
    if (path === "/auth/google/login" && !/^application\/json(?:;|$)/i.test(response.headers.get("content-type"))) {
      throw new ApiError("invalidResponse")
    }
    return readResult(response, schema, status, signal)
  })
}

export function getCsrfToken(signal) {
  return withCsrfToken(signal, csrf => csrf)
}

export function signup({ email, password, displayName }, signal, beforePost) {
  return post("/auth/signup", { email, password, displayName }, signupResult, signal, 201, beforePost)
}

export function verifyEmail({ email, password, code }, signal, beforePost) {
  return post("/auth/verify-email", { email, password, code }, verificationResult, signal, 200, beforePost)
}

export function resendVerificationCode({ email, password }, signal, beforePost) {
  return post("/auth/resend-verification-code", { email, password }, resendResult, signal, 200, beforePost)
}

export async function login({ email, password }, signal, beforePost) {
  const startedAt = Date.now()
  const result = await post("/auth/login", { email, password }, tokenResult, signal, 200, beforePost)
  return { candidate: createAccessToken(result, startedAt), user: result.user }
}

export async function googleChallenge(ticket) {
  const { beforePost } = takeGoogleRequest(ticket, "challenge")
  return postGoogleChallenge(undefined, beforePost)
}

async function postGoogleChallenge(signal, beforePost) {
  try {
    // Include CSRF acquisition and transport time in the challenge lifetime.
    const startedAt = Date.now()
    const { nonce, expiresIn } = await post(
      "/auth/google/challenge", undefined, googleChallengeResult, signal, 200, beforePost,
    )
    const expiresAt = startedAt + expiresIn * 1000
    if (!Number.isSafeInteger(startedAt) || !Number.isSafeInteger(expiresAt) || expiresAt <= Date.now()) {
      throw new ApiError("invalidResponse")
    }
    if (signal?.aborted) throw new ApiError("cancelled")
    return { nonce, expiresIn, expiresAt }
  } catch (error) {
    throw normalizeApiError(error)
  }
}

// Only the coordinated flight has the one-use object issued by GIS handling.
export async function googleLogin(ticket, beforePost) {
  const { credential } = takeGoogleRequest(ticket, "login")
  return postGoogleLogin({ credential }, undefined, beforePost)
}

async function postGoogleLogin(input, signal, beforePost) {
  try {
    const credential = input?.credential
    if (!validGoogleCredential(credential)) throw new ApiError("validation")

    const startedAt = Date.now()
    const result = await post("/auth/google/login", { credential }, tokenResult, signal, 200, beforePost)
    if (result.accessToken === credential) throw new ApiError("invalidResponse")
    const candidate = createAccessToken(result, startedAt)
    if (signal?.aborted) throw new ApiError("cancelled")
    return { candidate, user: result.user }
  } catch (error) {
    throw normalizeApiError(error)
  }
}

export async function refresh(signal, beforePost) {
  const startedAt = Date.now()
  const result = await post("/auth/refresh", undefined, tokenResult, signal, 200, beforePost)
  const candidate = createAccessToken(result, startedAt)
  if (signal?.aborted) throw new ApiError("cancelled")
  return { candidate, user: result.user }
}

export async function logout(signal, beforePost) {
  try {
    // The Fetch adapter reads an empty response as the empty string.
    await post("/auth/logout", undefined, z.literal(""), signal, 204, beforePost)
  } catch (error) {
    throw normalizeApiError(error)
  }
}

export async function getMe(token, signal) {
  const response = await api.get("/auth/me", { bearer: requireAccessToken(token), signal })
  return readResult(response, activeUser, 200, signal)
}
