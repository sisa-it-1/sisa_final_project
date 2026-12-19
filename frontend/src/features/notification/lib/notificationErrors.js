import { getApiErrorKey } from "../../../api/errorMessages.js"

const notificationKeys = Object.freeze({
  NTF_NOT_FOUND: "notification.errors.notFound",
  NTF_INVALID_PAGE: "notification.errors.invalidPage",
})

export function getNotificationErrorKey(error) {
  if (Object.hasOwn(notificationKeys, error?.code)) return notificationKeys[error.code]
  // A malformed 2xx body is not an HTTP problem: show the generic message.
  return getApiErrorKey(error)
}

// Access revocation: hide cached notifications and disable every action.
export function isNotificationAccessRevoked(error) {
  return error?.status === 401 || error?.status === 403
}

// Authorization, invalid requests and rate limits are not retried immediately.
export function canRetryNotificationRead(error) {
  if (error?.kind === "cancelled") return false
  if (error?.status >= 400 && error.status < 500) return false
  return true
}
