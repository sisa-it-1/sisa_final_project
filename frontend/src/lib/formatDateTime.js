const formatters = new Map()
const apiDateTime = /^(\d{4})-(\d{2})-(\d{2})T(?:[01]\d|2[0-3]):[0-5]\d(?::[0-5]\d(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})?$/

export function formatDateTime(value, language, timeZone) {
  const parts = typeof value === "string" && apiDateTime.exec(value)
  if (!parts) return null

  // Date.parse can silently roll invalid calendar days into the next month.
  const [year, month, day] = parts.slice(1).map(Number)
  const leapYear = year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0)
  const daysInMonth = [31, leapYear ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31]
  if (month < 1 || month > 12 || day < 1 || day > daysInMonth[month - 1]) return null

  // Preserve the browser's local interpretation of timestamps without an offset.
  const timestamp = Date.parse(value)
  if (!Number.isFinite(timestamp)) return null

  const locale = language === "ko" ? "ko-KR" : "ja-JP"
  const key = `${locale}:${timeZone ?? ""}`
  if (!formatters.has(key)) {
    formatters.set(key, new Intl.DateTimeFormat(locale, {
      dateStyle: "medium",
      timeStyle: "short",
      timeZone,
    }))
  }
  return formatters.get(key).format(timestamp)
}
