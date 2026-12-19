import assert from "node:assert/strict"
import { readdirSync, readFileSync } from "node:fs"
import { test } from "node:test"
import ja from "../src/i18n/locales/ja/notification.json" with { type: "json" }
import ko from "../src/i18n/locales/ko/notification.json" with { type: "json" }
import jaCommon from "../src/i18n/locales/ja/common.json" with { type: "json" }
import koCommon from "../src/i18n/locales/ko/common.json" with { type: "json" }

const read = path => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8")
const dir = new URL("../src/features/notification/", import.meta.url)
function sources(base = dir) {
  return readdirSync(base, { withFileTypes: true }).flatMap(entry =>
    entry.isDirectory() ? sources(new URL(`${entry.name}/`, base)) : [[entry.name, readFileSync(new URL(entry.name, base), "utf8")]])
}

function flat(object, prefix = "") {
  return Object.entries(object).flatMap(([key, value]) =>
    value && typeof value === "object" ? flat(value, `${prefix}${key}.`) : [`${prefix}${key}`])
}
const lookup = (locale, key) => key.split(".").reduce((value, part) => value?.[part], locale)

test("the notification route is below TenantRequired and the menu links to it", () => {
  const router = read("app/router/router.jsx")
  assert.match(router, /Component: TenantRequired,\s*children: \[\{ path: "notifications", Component: NotificationListPage \}\]/)
  assert.match(router, /\{ to: "\/notifications", labelKey: "notification\.menu", icon: Bell \}/)
  assert.equal(router.match(/path: "notifications"/g).length, 1)
})

test("Japanese and Korean notification files have identical, non-empty keys and are registered", () => {
  assert.deepEqual(flat(ja).sort(), flat(ko).sort())
  for (const locale of [ja, ko]) for (const key of flat(locale)) assert.ok(String(lookup(locale, key)).trim(), key)
  const i18n = read("i18n/index.js")
  assert.match(i18n, /import jaNotification from "\.\/locales\/ja\/notification\.json"/)
  assert.match(i18n, /import koNotification from "\.\/locales\/ko\/notification\.json"/)
  assert.match(i18n, /\.\.\.jaNotification/)
  assert.match(i18n, /\.\.\.koNotification/)
})

test("every statically used notification translation key exists in both languages", () => {
  const keys = new Set()
  for (const [, text] of sources()) for (const match of text.matchAll(/["'`](notification\.[A-Za-z0-9_.]+)["'`]/g)) keys.add(match[1])
  assert.ok(keys.size > 20)
  for (const key of keys) {
    for (const [name, locale] of [["ja", ja], ["ko", ko]]) assert.ok(lookup(locale, key) !== undefined, `${name}: ${key}`)
  }
  // Dynamic keys: event types, feedback reasons, filters.
  for (const type of ["TASK_ASSIGNED", "REPORT_SUBMITTED", "REPORT_APPROVED", "REPORT_REJECTED"]) {
    for (const locale of [ja, ko]) assert.ok(locale.notification.eventTypes[type])
  }
  for (const reason of ["committed", "stale", "uncertain", "notFound", "conflict", "read", "reloaded"]) {
    for (const locale of [ja, ko]) assert.ok(locale.notification.feedback[reason], reason)
  }
  for (const locale of [ja, ko]) assert.ok(locale.notification.filter.all && locale.notification.filter.unread)
})

test("the existing common notifications label is untouched", () => {
  assert.equal(jaCommon.common.notifications, "通知")
  assert.equal(koCommon.common.notifications, "알림")
})

test("the page consumes only the TenantRequired outlet context and rebuilds on user or tenant change", () => {
  const page = read("features/notification/pages/NotificationListPage.jsx")
  assert.match(page, /const context = useOutletContext\(\)/)
  assert.match(page, /key=\{JSON\.stringify\(\[context\?\.userId, context\?\.tenantId\]\)\}/)
  assert.doesNotMatch(page, /useParams|useSearchParams|useAuth|\/tenants\/me|[?&]tenantId=/)
})

test("notification code uses the protected transport only and has no polling, push, HTML injection or manual auth", () => {
  for (const [name, text] of sources()) {
    assert.doesNotMatch(text, /dangerouslySetInnerHTML|innerHTML/, name)
    assert.doesNotMatch(text, /refetchInterval|EventSource|WebSocket|setInterval/, name)
    assert.doesNotMatch(text, /from "axios"|[^e]fetch\(|localStorage|sessionStorage|csrf|["']Authorization["']|headers:/i, name)
    assert.doesNotMatch(text, /<a\s|<Link\s[^>]*assignments|\/assignments\/|\/reports\//, name)
  }
  const api = read("features/notification/api/notificationApi.js")
  assert.match(api, /createNotificationApi\(protectedApi\)/)
  const contract = read("features/notification/lib/notificationApiContract.js")
  assert.doesNotMatch(contract, /\/api\/notifications/)
})

test("the list query is gated by scope and revocation, and never retries mutations or reads automatically", () => {
  const hooks = read("features/notification/hooks/useNotificationQueries.js")
  assert.match(hooks, /enabled: ready && !blocked/)
  assert.match(hooks, /retry: false/)
  assert.doesNotMatch(hooks, /useMutation/)
  assert.match(hooks, /removeQueries/)
  assert.match(hooks, /refetchType: "none"/)
})

test("the page wires filter, paging and a page-level reload action to the unresolved-write state", () => {
  const page = read("features/notification/pages/NotificationListPage.jsx")
  assert.match(page, /notificationControls\(state, query\.isFetching\)/)
  assert.match(page, /disabled=\{controls\.filterDisabled\}/)
  assert.match(page, /controls\.reload && \(/)
  assert.match(page, /flow\.reload\(refetch\)/)
  assert.match(page, /controls\.pagingDisabled/)
  // The reload action sits outside the item list, so it cannot depend on a visible item.
  assert.ok(page.indexOf("controls.reload && (") < page.indexOf("showItems && ("))
  const item = read("features/notification/components/NotificationItem.jsx")
  assert.doesNotMatch(item, /onReload|reloadRequired/)
})
