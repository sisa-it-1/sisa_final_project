import assert from "node:assert/strict"
import { readdirSync, readFileSync } from "node:fs"
import { test } from "node:test"
import ja from "../src/i18n/locales/ja/dashboard.json" with { type: "json" }
import ko from "../src/i18n/locales/ko/dashboard.json" with { type: "json" }

const read = path => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8")
const dir = new URL("../src/features/dashboard/", import.meta.url)
function sources(base = dir) {
  return readdirSync(base, { withFileTypes: true }).flatMap(entry =>
    entry.isDirectory() ? sources(new URL(`${entry.name}/`, base)) : [[entry.name, readFileSync(new URL(entry.name, base), "utf8")]])
}

function flat(object, prefix = "") {
  return Object.entries(object).flatMap(([key, value]) =>
    value && typeof value === "object" ? flat(value, `${prefix}${key}.`) : [`${prefix}${key}`])
}
const lookup = (locale, key) => key.split(".").reduce((value, part) => value?.[part], locale)

test("the dashboard route is below TenantRequired and the menu links to it", () => {
  const router = read("app/router/router.jsx")
  assert.match(router, /Component: TenantRequired,\s*children: \[\{ path: "dashboard", Component: DashboardPage \}\]/)
  assert.match(router, /\{ to: "\/dashboard", labelKey: "dashboard\.menu", icon: LayoutDashboard \}/)
  assert.equal(router.match(/path: "dashboard"/g).length, 1)
})

test("the dashboard uses the protected transport and never selects a tenant itself", () => {
  const all = sources().map(([, text]) => text).join("\n")
  assert.match(read("features/dashboard/api/dashboardApi.js"), /createDashboardApi\(protectedApi\)/)
  assert.doesNotMatch(all, /from "axios"|api\/client(\.js)?"|useParams|tenant-context|localStorage/)
})

test("Japanese and Korean dashboard files have identical, non-empty keys and are registered", () => {
  assert.deepEqual(flat(ja).sort(), flat(ko).sort())
  for (const locale of [ja, ko]) for (const key of flat(locale)) assert.ok(String(lookup(locale, key)).trim(), key)
  const i18n = read("i18n/index.js")
  assert.match(i18n, /import jaDashboard from "\.\/locales\/ja\/dashboard\.json"/)
  assert.match(i18n, /import koDashboard from "\.\/locales\/ko\/dashboard\.json"/)
  assert.match(i18n, /\.\.\.jaDashboard/)
  assert.match(i18n, /\.\.\.koDashboard/)
})

test("every statically used dashboard translation key exists in both languages", () => {
  const keys = new Set()
  for (const [, text] of sources()) for (const match of text.matchAll(/["'`](dashboard\.[A-Za-z0-9_.]+)["'`]/g)) keys.add(match[1])
  assert.ok(keys.size > 10)
  for (const key of keys) {
    for (const [name, locale] of [["ja", ja], ["ko", ko]]) assert.ok(lookup(locale, key) !== undefined, `${name}: ${key}`)
  }
  // Dynamic keys: status labels.
  for (const field of ["assignedCount", "inReviewCount", "approvedCount", "rejectedCount", "cancelledCount"]) {
    for (const locale of [ja, ko]) assert.ok(locale.dashboard.status[field], field)
  }
})
