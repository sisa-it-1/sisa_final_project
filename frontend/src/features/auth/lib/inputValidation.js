import { z } from "zod"

// Java Character.isWhitespace includes the file separators but excludes
// non-breaking spaces. Unlike JS trim(), it also leaves the BOM intact.
function isJavaWhitespace(char) {
  const code = char.charCodeAt(0)
  return (code >= 9 && code <= 13) || (code >= 28 && code <= 31) ||
    (/\p{Z}/u.test(char) && !/[\u00a0\u2007\u202f]/u.test(char))
}

export function strip(value) {
  let start = 0
  let end = value.length
  while (start < end && isJavaWhitespace(value[start])) start++
  while (end > start && isJavaWhitespace(value[end - 1])) end--
  return value.slice(start, end)
}

// Hibernate Validator accepts quoted local parts and single-label domains.
// SignupRequest restricts the normalized address to printable ASCII.
const atom = /[a-z0-9!#$%&'*+/=?^_`{|}~-]+|"(?:[^"\\]|\\["\\])+"/.source
const localPart = new RegExp(`^(?:${atom})(?:\\.(?:${atom}))*$`)
const domainLabel = /^[a-z0-9!#$%&'*+/=?^_`{|}~-]+$/
const ipv6 = z.ipv6()

function isIpv6Literal(address) {
  // Hibernate accepts link-local zone IDs and a subset of embedded IPv4 forms.
  if (address.includes("%")) {
    return address.length + 7 <= 63 && /^fe80:(?::[0-9a-f]{0,4}){0,4}%[a-z0-9]+$/.test(address)
  }
  if (address.includes(".")) {
    const prefix = address.slice(0, address.lastIndexOf(":") + 1)
    if (!/^(?:::(?:ffff(?::0{1,4})?:)?|(?:[0-9a-f]{1,4}:){1,4}:)$/.test(prefix)) return false
  }
  return ipv6.safeParse(address).success
}

export function isEmail(value) {
  const at = value.lastIndexOf("@")
  if (value.length > 254 || at < 1 || at > 64 || /[^\x21-\x7e]/.test(value)) return false
  if (!localPart.test(value.slice(0, at))) return false

  const domain = value.slice(at + 1)
  if (/^\[\d{1,3}(?:\.\d{1,3}){3}\]$/.test(domain)) return true
  if (domain.startsWith("[ipv6:") && domain.endsWith("]")) {
    return isIpv6Literal(domain.slice(6, -1))
  }
  return domain.split(".").every(label =>
    label.length <= 63 && !label.startsWith("-") && !label.endsWith("-") && domainLabel.test(label)
  )
}

export function passwordError(value) {
  const points = Array.from(value)
  if (points.every(isJavaWhitespace)) return "validation.required"
  // In Unicode mode a surrogate code point here can only be unpaired.
  if (value.includes("\0") || /\p{Cs}/u.test(value)) return "validation.passwordInvalid"
  if (points.length < 8) return "validation.passwordShort"
  if (new TextEncoder().encode(value).length > 72) return "validation.passwordBytes"
}
