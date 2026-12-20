import assert from "node:assert/strict"
import { readFileSync } from "node:fs"
import { describe, test } from "node:test"
import {
  REPORT_TRANSLATION_LANGUAGES,
  currentReportTranslation,
  getReportTranslationErrorKey,
  initialTranslationLanguage,
} from "../src/features/reports/lib/reportTranslation.js"
import jaReports from "../src/i18n/locales/ja/reports.json" with { type: "json" }
import koReports from "../src/i18n/locales/ko/reports.json" with { type: "json" }

const read = path => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8")
const lookup = (locale, key) => key.split(".").reduce((value, part) => value?.[part], locale)

const response = {
  reportId: "701",
  sourceVersion: 1,
  targetLanguage: "ko",
  translatedMemo: "[ko] 作業完了",
  translatedRejectionReason: "[ko] 写真を追加してください",
}
const shown = { reportId: "701", sourceVersion: 1, targetLanguage: "ko" }

describe("業務報告の翻訳（TRN-API-03）", () => {
  test("報告・version・言語がすべて一致するときだけ翻訳を表示する", () => {
    assert.equal(currentReportTranslation(response, shown), response)
    // 数値の ID と文字列の version でも同じ値なら一致とみなす
    assert.equal(currentReportTranslation(response, { ...shown, reportId: 701, sourceVersion: "1" }), response)
  })

  test("別の報告・古い version・別の言語・応答なしは表示しない", () => {
    assert.equal(currentReportTranslation(null, shown), null)
    assert.equal(currentReportTranslation(undefined, shown), null)
    assert.equal(currentReportTranslation(response, { ...shown, reportId: "702" }), null)
    // 承認・却下で version が上がった報告に、古い翻訳を出さない
    assert.equal(currentReportTranslation(response, { ...shown, sourceVersion: 2 }), null)
    assert.equal(currentReportTranslation(response, { ...shown, sourceVersion: null }), null)
    assert.equal(currentReportTranslation(response, { ...shown, targetLanguage: "en" }), null)
    assert.equal(currentReportTranslation({ ...response, translatedMemo: null }, shown), null)
  })

  test("却下理由がない報告の翻訳も表示できる", () => {
    const memoOnly = { ...response, translatedRejectionReason: null }
    assert.equal(currentReportTranslation(memoOnly, shown), memoOnly)
  })

  test("翻訳のエラーは翻訳の文言に、報告のエラーは reportFlow の文言に、それ以外は共通の文言に対応する", () => {
    assert.equal(getReportTranslationErrorKey({ code: "TRN_RATE_LIMITED" }), "reportFlow.translation.errors.TRN_RATE_LIMITED")
    assert.equal(getReportTranslationErrorKey({ code: "TRN_LANGUAGE_UNSUPPORTED" }), "reportFlow.translation.errors.TRN_LANGUAGE_UNSUPPORTED")
    assert.equal(getReportTranslationErrorKey({ code: "TRN_PROVIDER_UNAVAILABLE" }), "reportFlow.translation.errors.TRN_PROVIDER_UNAVAILABLE")
    // Redis の障害は「翻訳サービスを利用できない」と案内する
    assert.equal(getReportTranslationErrorKey({ code: "TRN_RATE_LIMIT_UNAVAILABLE" }), "reportFlow.translation.errors.TRN_PROVIDER_UNAVAILABLE")
    assert.equal(getReportTranslationErrorKey({ code: "RPT_NOT_FOUND" }), "reportFlow.errors.RPT_NOT_FOUND")
    assert.equal(getReportTranslationErrorKey({ code: "RPT_FORBIDDEN" }), "reportFlow.errors.RPT_FORBIDDEN")
    assert.match(getReportTranslationErrorKey({ code: "TASK_ACCESS_DENIED", status: 403 }), /^errors\./)
  })

  test("最初の言語は画面が韓国語なら韓国語、それ以外は日本語", () => {
    assert.equal(initialTranslationLanguage("ko"), "ko")
    assert.equal(initialTranslationLanguage("ja"), "ja")
    assert.equal(initialTranslationLanguage(undefined), "ja")
  })

  test("翻訳の文言が日本語・韓国語の両方にある", () => {
    const keys = ["language", "translate", "translating", "machine", "showOriginal", "failed", "memo", "rejectionReason"]
      .map(key => `reportFlow.translation.${key}`)
    for (const code of REPORT_TRANSLATION_LANGUAGES) keys.push(`reportFlow.translation.languages.${code}`)
    for (const code of ["TRN_LANGUAGE_UNSUPPORTED", "TRN_RATE_LIMITED", "TRN_PROVIDER_UNAVAILABLE"]) {
      keys.push(`reportFlow.translation.errors.${code}`)
    }
    for (const key of keys) {
      for (const [name, locale] of [["ja", jaReports], ["ko", koReports]]) {
        const value = lookup(locale, key)
        assert.ok(typeof value === "string" && value.trim(), `${name}: ${key}`)
      }
    }
  })

  test("API は POST /reports/{id}/translations に言語だけを送る", () => {
    const api = read("features/reports/api/reportApi.js")
    assert.match(api, /export function translateReport\(reportId, targetLanguage, signal\)/)
    assert.match(api, /`\/reports\/\$\{reportId\}\/translations`,\s*\{ targetLanguage \}/)
  })

  test("報告詳細に翻訳を表示し、報告が変わったら作り直す", () => {
    const detail = read("features/reports/components/ReportDetail.jsx")
    assert.match(detail, /<ReportTranslation\s+key=\{report\.id\}\s+scope=\{scope\}\s+report=\{report\}/)
    const component = read("features/reports/components/ReportTranslation.jsx")
    // 自動で再送しない・会社が選ばれていなければ送らない・言語を変えたら前の結果を消す
    assert.match(component, /retry: false/)
    assert.match(component, /if \(!scope\.ready \|\| translate\.isPending\) return/)
    assert.match(component, /setLanguage\(event\.target\.value\)\s*\n\s*translate\.reset\(\)/)
    assert.match(component, /sourceVersion: report\.version/)
    assert.doesNotMatch(component, /<ErrorState/)
  })
})