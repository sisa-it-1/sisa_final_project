import { getApiErrorKey } from "../api/errorMessages.js"

// fieldMap is defined by the form, e.g. { displayName: "name", email: "email" }.
export function setServerErrors(error, setError, fieldMap = {}, translate) {
  if (error?.kind === "cancelled") return

  const targets = new Set()
  if (error?.kind === "validation" && Array.isArray(error.fieldErrors)) {
    for (const item of error.fieldErrors) {
      const field = item?.field
      const name = typeof field === "string" && Object.hasOwn(fieldMap, field)
        ? fieldMap[field]
        : null
      targets.add(typeof name === "string" && name ? name : "root.server")
    }
  }

  if (!targets.size) targets.add("root.server")
  const message = translate?.(getApiErrorKey(error)) ?? (
    error?.kind === "validation" ? "入力内容を確認してください" : "処理に失敗しました"
  )
  for (const name of targets) {
    setError(name, { type: "server", message })
  }
}
