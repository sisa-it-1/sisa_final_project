import { env } from "node:process"
import viteConfig from "../vite.config.js"

export const development = { command: "serve", mode: "development" }
export const production = { command: "build", mode: "production" }
export const publicOrigin = "https://app.example.test"

export function configuredOrigin(options) {
  return JSON.parse(viteConfig(options).define["import.meta.env.AUTH_ORIGIN"])
}

export function setPublicOrigin(t, origin) {
  const previous = env.AUTH_PUBLIC_ORIGIN
  t.after(() => {
    if (previous === undefined) delete env.AUTH_PUBLIC_ORIGIN
    else env.AUTH_PUBLIC_ORIGIN = previous
  })
  if (origin === undefined) delete env.AUTH_PUBLIC_ORIGIN
  else env.AUTH_PUBLIC_ORIGIN = origin
}
