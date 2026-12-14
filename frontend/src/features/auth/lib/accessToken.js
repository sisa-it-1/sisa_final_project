import { ApiError } from "../../../api/errors.js"

let current = null

// Match BearerTokenResolver's wire format only. The server verifies the JWT.
function isValid(token) {
  return token?.tokenType === "Bearer" &&
    typeof token.accessToken === "string" && token.accessToken.length <= 4096 &&
    /^[\w-]+\.[\w-]+\.[\w-]+$/.test(token.accessToken) &&
    Number.isSafeInteger(token.expiresIn) && token.expiresIn > 0 &&
    Number.isSafeInteger(token.expiresIn * 1000) &&
    Number.isSafeInteger(token.expiresAt) && token.expiresAt > Date.now()
}

export function createAccessToken({ accessToken, tokenType, expiresIn }, startedAt) {
  if (!Number.isSafeInteger(expiresIn) || !Number.isSafeInteger(startedAt)) {
    throw new ApiError("invalidResponse")
  }

  const expiresAt = startedAt + expiresIn * 1000
  const token = { accessToken, tokenType, expiresIn, expiresAt }
  if (!isValid(token)) throw new ApiError("invalidResponse")
  return Object.freeze(token)
}

// Only the caller that has confirmed /me should commit a candidate.
export function setAccessToken(token) {
  if (!isValid(token)) throw new ApiError("authentication")
  const { accessToken, tokenType, expiresIn, expiresAt } = token
  current = Object.freeze({ accessToken, tokenType, expiresIn, expiresAt })
}

export function getAccessToken() {
  if (!isValid(current)) clearAccessToken()
  return current
}

// Rendering a route must not mutate the token store.
export function hasAccessToken(expiresAt) {
  return current?.expiresAt === expiresAt && isValid(current)
}

export function clearAccessToken() {
  current = null
}

export function requireAccessToken(token) {
  if (!isValid(token)) throw new ApiError("authentication")
  return { accessToken: token.accessToken, expiresAt: token.expiresAt }
}
