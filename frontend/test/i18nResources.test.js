import assert from "node:assert/strict"
import { readFileSync, readdirSync } from "node:fs"
import { test } from "node:test"
import { formatDateTime } from "../src/lib/formatDateTime.js"
import { ASSIGNMENT_STATUSES, TASK_STATUSES } from "../src/features/task/lib/taskApiContract.js"
import { reportStatusLabel } from "../src/features/reports/lib/reportStatusLabel.js"

const storageKey = "tsunagu-work.language"
const storage = new Map([[storageKey, "ko"]])
Object.defineProperty(globalThis, "localStorage", {
  configurable: true,
  value: { getItem: key => storage.get(key), setItem: (key, value) => storage.set(key, value) },
})
globalThis.document = { documentElement: {} }

const { default: i18n, i18nReady, languages } = await import("../src/i18n/index.js")
await i18nReady

const locales = new URL("../src/i18n/locales/", import.meta.url)
const src = new URL("../src/", import.meta.url)
const flatten = (object, prefix = "") => Object.entries(object).flatMap(([key, value]) => {
  const path = prefix + key
  return value && typeof value === "object" ? flatten(value, path + ".") : [[path, value]]
})
const variables = value => [...value.matchAll(/{{\s*(\w+).*?}}/g)].map(match => match[1]).sort()

test("i18next registers each locale file without losing or overwriting a top-level resource", () => {
  const files = readdirSync(new URL("ja/", locales))
  for (const language of languages) {
    const folder = new URL(`${language}/`, locales)
    assert.deepEqual(readdirSync(folder), files)
    const resourceNames = new Set()

    for (const file of files) {
      const data = JSON.parse(readFileSync(new URL(file, folder), "utf8"))
      const name = file.replace(/\.json$/, "")
      const resource = ["errors", "validation"].includes(name) ? { [name]: data } : data
      for (const key of Object.keys(resource)) {
        assert.ok(!resourceNames.has(key), `${language}: duplicate ${key} in ${file}`)
        resourceNames.add(key)
      }
      for (const [key, value] of flatten(resource)) {
        assert.equal(i18n.getResource(language, "translation", key), value, `${language}: ${key}`)
      }
    }

    assert.deepEqual(Object.keys(i18n.getResourceBundle(language, "translation")).sort(), [...resourceNames].sort())
  }
})

test("registered Japanese and Korean resources have matching keys and interpolation variables", () => {
  const [ja, ko] = languages.map(language => new Map(flatten(i18n.getResourceBundle(language, "translation"))))
  assert.deepEqual([...ja.keys()].sort(), [...ko.keys()].sort())
  for (const [key, value] of ja) {
    const translation = ko.get(key)
    assert.ok(typeof value === "string" && value.trim(), `ja: ${key}`)
    assert.ok(typeof translation === "string" && translation.trim(), `ko: ${key}`)
    assert.deepEqual(variables(value), variables(translation), key)
  }
})

test("literal translation calls and navigation keys resolve in both active languages", () => {
  const files = readdirSync(src, { recursive: true }).filter(file => /\.jsx?$/.test(file))
  const keys = new Set()
  for (const file of files) {
    const source = readFileSync(new URL(file, src), "utf8")
    const calls = source.matchAll(/\bt\(\s*(\[[^\]\n]+\]|[^\n()]+?)(?=,|\))/g)
    for (const [, argumentsText] of calls) {
      for (const [, key] of argumentsText.matchAll(/["'`]([\w]+(?:\.[\w]+)+)["'`]/g)) keys.add(key)
    }
    for (const [, key] of source.matchAll(/\blabelKey:\s*"([\w.]+)"/g)) keys.add(key)
  }
  assert.ok(keys.size > 200)
  for (const language of languages) {
    const t = i18n.getFixedT(language)
    for (const key of keys) {
      assert.equal(typeof i18n.getResource(language, "translation", key), "string", `${language}: ${key}`)
      assert.notEqual(t(key), key, `${language}: ${key}`)
    }
  }
})

test("each assignment and report status resolves to the agreed label and unknown reports use the fallback", () => {
  const expected = {
    ja: ["割当済み", "確認中", "承認済み", "差し戻し", "取消済み"],
    ko: ["할당됨", "검토 중", "승인 완료", "반려", "취소됨"],
  }
  for (const language of languages) {
    const t = i18n.getFixedT(language)
    assert.deepEqual(ASSIGNMENT_STATUSES.map(status => t(`reportFlow.assignmentStatus.${status}`)), expected[language])
    for (const status of TASK_STATUSES) assert.notEqual(t(`task.status.${status}`), `task.status.${status}`)
    assert.equal(reportStatusLabel(t, "APPROVED"), expected[language][2])
    assert.equal(reportStatusLabel(t, "REJECTED"), expected[language][3])
    assert.equal(reportStatusLabel(t, "SUBMITTED"), language === "ja" ? "提出済み" : "제출 완료")
    for (const unknown of ["title", "CANCELLED", "FUTURE_STATUS", null]) {
      assert.equal(reportStatusLabel(t, unknown), t("common.unknownStatus"))
    }
  }
})

test("report actions, revision numbers and paging use each locale's wording", () => {
  const cases = {
    ja: ["検索", "報告履歴", "第2版", "前へ", "次へ", "この報告書を承認しますか？", "この報告書を差し戻しますか？"],
    ko: ["검색", "보고 이력", "2차 보고", "이전", "다음", "이 보고서를 승인하시겠습니까?", "이 보고서를 반려하시겠습니까?"],
  }
  for (const language of languages) {
    const t = i18n.getFixedT(language)
    const keys = ["search", "history", "revision", "previous", "next", "approveConfirm", "rejectConfirm"]
    assert.deepEqual(keys.map(key => t(`reports.${key}`, { revision: 2 })), cases[language])
  }
})

test("the real bootstrap restores a saved language and switches both directions without touching other storage", async () => {
  storage.set("unrelated-setting", "keep")
  assert.equal(i18n.resolvedLanguage, "ko")
  assert.equal(document.documentElement.lang, "ko")
  for (const language of ["ja", "ko"]) {
    await i18n.changeLanguage(language)
    assert.equal(document.documentElement.lang, language)
    assert.equal(storage.get(storageKey), language)
    assert.equal(i18n.t("task.assignmentMenu"), language === "ja" ? "割当業務" : "할당 업무")
  }
  assert.equal(storage.get("unrelated-setting"), "keep")
  i18n.off("languageChanged")
  const reloaded = await import("../src/i18n/index.js?reload")
  await reloaded.i18nReady
  assert.equal(reloaded.default.resolvedLanguage, "ko")
  assert.equal(document.documentElement.lang, "ko")
})

test("an API LocalDateTime displays the same local date and clock time in both locales", () => {
  const value = "2026-12-24T10:08:37"
  assert.equal(formatDateTime(value, "ja"), "2026/12/24 10:08")
  assert.match(formatDateTime(value, "ko"), /2026\. 12\. 24\..*10:08/)
  assert.equal(value, "2026-12-24T10:08:37")
})

test("explicit offsets represent the same instant and retain the requested display zone", () => {
  const withOffset = "2026-12-24T23:08:37.123456+09:00"
  const utc = "2026-12-24T14:08:37.123456Z"
  for (const language of languages) {
    assert.equal(formatDateTime(withOffset, language), formatDateTime(utc, language))
    assert.equal(formatDateTime(withOffset, language, "Asia/Tokyo"), formatDateTime(utc, language, "Asia/Tokyo"))
  }
  assert.equal(formatDateTime(withOffset, "ja", "UTC"), "2026/12/24 14:08")
  assert.equal(formatDateTime(withOffset, "ja", "Asia/Tokyo"), "2026/12/24 23:08")
})

test("missing and invalid API dates leave the translated fallback to the screen", () => {
  for (const value of [null, undefined, "", "invalid", "2026-02-30T10:00:00", "2026-12-24T24:00:00", 0]) {
    for (const language of languages) assert.equal(formatDateTime(value, language), null)
  }
})
