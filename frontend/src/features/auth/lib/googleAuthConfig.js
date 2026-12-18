// Configuration alone says nothing about the backend, Auth Owner or session.
export function getGoogleAuthConfig({ browser = globalThis, env } = {}) {
  // Only Node tests supply deployment settings. In Vite the same define as
  // Auth Owner is null for builds, Preview and unsupported server modes.
  if (import.meta.env?.MODE !== undefined) {
    if (browser !== globalThis) return null
    env = {
      AUTH_ORIGIN: import.meta.env.AUTH_ORIGIN,
      VITE_GOOGLE_AUTH_ENABLED: import.meta.env.VITE_GOOGLE_AUTH_ENABLED,
      VITE_GOOGLE_CLIENT_ID: import.meta.env.VITE_GOOGLE_CLIENT_ID,
    }
  }

  if (env?.VITE_GOOGLE_AUTH_ENABLED !== "true") return null
  const clientId = env.VITE_GOOGLE_CLIENT_ID
  // Match GoogleAuthProperties without assuming a particular project number.
  if (typeof clientId !== "string" || clientId.length > 255 ||
    !/^[A-Za-z0-9-]+\.apps\.googleusercontent\.com$/.test(clientId)) return null

  const origin = env.AUTH_ORIGIN
  try {
    if (!origin || origin === "null" || new URL(origin).origin !== origin ||
      browser.location.origin !== origin) return null
  } catch {
    return null
  }
  return { clientId }
}
