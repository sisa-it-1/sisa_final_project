import { env } from "node:process"
import viteConfig from "../vite.config.js"

export const development = { command: "serve", mode: "development" }
export const production = { command: "build", mode: "production" }
export const publicOrigin = "https://app.example.test"

export function configuredOrigin(options) {
  return JSON.parse(viteConfig(options).define["import.meta.env.AUTH_ORIGIN"])
}

export function setPublicOrigin(t, origin) {
  setEnvironment(t, "AUTH_PUBLIC_ORIGIN", origin)
}

export function setDockerNginxPort(t, port) {
  setEnvironment(t, "DOCKER_NGINX_PORT", port)
}

function setEnvironment(t, name, value) {
  const previous = env[name]
  t.after(() => {
    if (previous === undefined) delete env[name]
    else env[name] = previous
  })
  if (value === undefined) delete env[name]
  else env[name] = value
}
