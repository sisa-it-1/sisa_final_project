import assert from "node:assert/strict"
import { readdirSync, readFileSync } from "node:fs"
import { describe, test } from "node:test"
import {
  assignmentVersionNumber,
  buildSubmitRequest,
  invalidateRelated,
  parseAssignmentParam,
  reportAssignmentMode,
  reportRelatedKeys,
} from "../src/features/reports/lib/reportAssignmentFlow.js"
import { taskQueryScope } from "../src/features/task/lib/taskQueryScope.js"
import { dashboardQueryScope } from "../src/features/dashboard/lib/dashboardQueryScope.js"
import jaReports from "../src/i18n/locales/ja/reports.json" with { type: "json" }
import koReports from "../src/i18n/locales/ko/reports.json" with { type: "json" }
import jaCommon from "../src/i18n/locales/ja/common.json" with { type: "json" }
import koCommon from "../src/i18n/locales/ko/common.json" with { type: "json" }

const read = path => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8")
const dir = new URL("../src/features/reports/", import.meta.url)
function sources(base = dir) {
  return readdirSync(base, { withFileTypes: true }).flatMap(entry =>
    entry.isDirectory()
      ? sources(new URL(`${entry.name}/`, base))
      : [[entry.name, readFileSync(new URL(entry.name, base), "utf8")]])
}
function flat(object, prefix = "") {
  return Object.entries(object).flatMap(([key, value]) =>
    value && typeof value === "object" ? flat(value, `${prefix}${key}.`) : [`${prefix}${key}`])
}
const lookup = (locale, key) => key.split(".").reduce((value, part) => value?.[part], locale)

describe("URL の割当 ID", () => {
  test("Long の範囲内の 10 進文字列だけを受け付け、精度を失わない", () => {
    assert.equal(parseAssignmentParam("1"), "1")
    assert.equal(parseAssignmentParam("9223372036854775807"), "9223372036854775807")
    for (const raw of [null, undefined, "", "0", "01", "-1", "1.5", "1e3", " 1", "abc", "9223372036854775808", 12]) {
      assert.equal(parseAssignmentParam(raw), null, String(raw))
    }
  })
})

describe("割当詳細による表示モード", () => {
  test("canSubmit が true で ASSIGNED なら提出、REJECTED なら再提出になる", () => {
    assert.equal(reportAssignmentMode({ status: "ASSIGNED", canSubmit: true }), "submit")
    assert.equal(reportAssignmentMode({ status: "REJECTED", canSubmit: true }), "resubmit")
  })

  test("canSubmit が false なら状態にかかわらず提出フォームを開かない", () => {
    assert.equal(reportAssignmentMode({ status: "ASSIGNED", canSubmit: false }), "notAllowed")
    assert.equal(reportAssignmentMode({ status: "REJECTED", canSubmit: false }), "notAllowed")
    assert.equal(reportAssignmentMode({ status: "IN_REVIEW", canSubmit: false }), "inReview")
    assert.equal(reportAssignmentMode({ status: "APPROVED", canSubmit: false }), "approved")
    assert.equal(reportAssignmentMode({ status: "CANCELLED", canSubmit: false }), "cancelled")
  })

  test("提出できない状態では canSubmit が true でもフォームを開かない", () => {
    for (const status of ["IN_REVIEW", "APPROVED", "CANCELLED"]) {
      assert.notEqual(reportAssignmentMode({ status, canSubmit: true }), "submit")
      assert.notEqual(reportAssignmentMode({ status, canSubmit: true }), "resubmit")
    }
    for (const value of [undefined, null, {}, { status: "UNKNOWN", canSubmit: true }, { status: "ASSIGNED", canSubmit: "true" }]) {
      assert.equal(reportAssignmentMode(value), "notAllowed")
    }
  })
})

describe("提出リクエストの契約", () => {
  test("assignmentVersion は最新の割当詳細の version を数値で使い、0 も許可する", () => {
    const photos = [{ id: "11" }, { id: "12" }]
    assert.deepEqual(buildSubmitRequest({ memo: "  完了しました  ", photos, assignment: { version: 3 } }), {
      memo: "完了しました",
      attachmentIds: ["11", "12"],
      assignmentVersion: 3,
    })
    assert.equal(buildSubmitRequest({ memo: "a", photos, assignment: { version: 0 } }).assignmentVersion, 0)
    assert.equal(buildSubmitRequest({ memo: "a", photos, assignment: { version: "7" } }).assignmentVersion, 7)
  })

  test("安全に送れない version では提出リクエストを作らない", () => {
    for (const version of [undefined, null, -1, 1.5, "01", "9007199254740993", {}]) {
      assert.equal(assignmentVersionNumber({ version }), null, String(version))
      assert.throws(() => buildSubmitRequest({ memo: "a", photos: [], assignment: { version } }), TypeError)
    }
  })

  test("提出フォームに割当 ID と version の手入力欄がなく、URL の version を使わない", () => {
    const form = read("features/reports/components/ReportSubmitForm.jsx")
    assert.doesNotMatch(form, /reports\.assignmentId|reports\.version|setAssignmentId|setVersion|initialVersion|initialAssignmentId/)
    assert.match(form, /const assignmentId = assignment\.id/)
    assert.match(form, /buildSubmitRequest\(\{ memo, photos, assignment \}\)/)
    assert.match(form, /!refreshing &&/)
    const page = read("pages/ReportPage.jsx")
    assert.doesNotMatch(page, /params\.get\("assignmentVersion"\)/)
    assert.match(page, /parseAssignmentParam\(params\.get\("assignmentId"\)\)/)
  })
})

describe("割当との連携画面", () => {
  test("割当詳細は既存の task フックで取得し、提出可能なときだけフォームを開く", () => {
    const panel = read("features/reports/components/ReportAssignmentPanel.jsx")
    assert.match(panel, /import \{ useAssignment \} from "@\/features\/task\/hooks\/useAssignmentQueries"/)
    assert.match(panel, /const query = useAssignment\(context, assignmentId\)/)
    assert.match(panel, /const formOpen = mode === "submit" \|\| mode === "resubmit"/)
    assert.match(panel, /\{formOpen \? \(\s*<ReportSubmitForm/)
    assert.match(panel, /refreshing=\{query\.isFetching\}/)
    assert.match(panel, /resubmit=\{mode === "resubmit"\}/)
    for (const key of ["title", "branchId", "status", "canSubmit"]) assert.match(panel, new RegExp(`assignment\\.${key}`))
  })

  test("割当 ID がなければ提出と履歴を出さず、割当一覧へ案内する。承認待ち一覧は従来どおり表示する", () => {
    const page = read("pages/ReportPage.jsx")
    assert.match(page, /\{assignmentId \? \(/)
    assert.match(page, /\) : \(\s*<ReportAssignmentGuide \/>\s*\)\}/)
    assert.match(page, /\)\}\s*(\{\/\*[^]*?\*\/\}\s*)?<ReportReviewQueue/)
    const panel = read("features/reports/components/ReportAssignmentPanel.jsx")
    assert.match(panel, /export function ReportAssignmentGuide\(\)[\s\S]*?<Link to="\/assignments">/)
  })

  test("報告履歴には割当 ID の手入力検索がなく、URL の割当 ID に固定される", () => {
    const history = read("features/reports/components/ReportHistory.jsx")
    assert.doesNotMatch(history, /<form|<Input|inputId|setAssignmentId|handleSearch/)
    assert.match(history, /assignmentId = "",/)
    assert.match(history, /queryKey: scope\.historyKey\(assignmentId, page\)/)
  })

  test("承認待ち一覧の表示条件は変えない", () => {
    const queue = read("features/reports/components/ReportReviewQueue.jsx")
    assert.match(queue, /enabled: scope\.ready && opened,/)
    const actions = read("features/reports/components/ReportReviewActions.jsx")
    assert.match(actions, /if \(report\.status !== "SUBMITTED"\) return null/)
  })
})

describe("提出・承認・却下後のキャッシュ更新", () => {
  test("関連キーは task とダッシュボードのスコープ関数と完全に一致し、会社ごとに分かれる", () => {
    const context = { userId: 1, tenantId: "7" }
    assert.deepEqual(reportRelatedKeys(context), [
      taskQueryScope(context).assignmentsKey,
      dashboardQueryScope(context).key,
    ])
    assert.deepEqual(reportRelatedKeys(context), [["assignments", 1, "7"], ["dashboard", "1", "7"]])
    assert.notDeepEqual(reportRelatedKeys(context), reportRelatedKeys({ userId: 1, tenantId: "8" }))
    for (const invalid of [undefined, {}, { userId: 1 }, { userId: 1, tenantId: "x" }]) {
      assert.deepEqual(reportRelatedKeys(invalid), [])
    }
  })

  test("渡されたキーだけを無効化し、全体の無効化はしない", () => {
    const calls = []
    invalidateRelated({ invalidateQueries: options => calls.push(options) }, [["assignments", 1, "7"], ["dashboard", "1", "7"]])
    assert.deepEqual(calls, [{ queryKey: ["assignments", 1, "7"] }, { queryKey: ["dashboard", "1", "7"] }])
  })

  test("提出・承認・却下の成功時に、クリック時点で固定した関連キーを無効化する", () => {
    for (const name of ["ReportSubmitForm", "ReportReviewActions"]) {
      const text = read(`features/reports/components/${name}.jsx`)
      assert.match(text, /const relatedKeys = reportRelatedKeys\(context\)/, name)
      assert.match(text, /invalidateRelated\(queryClient, relatedKeys\)/, name)
      assert.ok(text.indexOf("const relatedKeys") < text.indexOf("invalidateRelated(queryClient"), name)
    }
    const queue = read("features/reports/components/ReportReviewQueue.jsx")
    assert.match(queue, /<ReportReviewActions\s+scope=\{scope\}\s+context=\{context\}/)
  })
})

describe("reportFlow の翻訳", () => {
  test("日本語と韓国語のキーが一致し、空の値がない", () => {
    assert.deepEqual(Object.keys(jaReports), ["reportFlow"])
    assert.deepEqual(Object.keys(koReports), ["reportFlow"])
    assert.deepEqual(flat(jaReports).sort(), flat(koReports).sort())
    for (const locale of [jaReports, koReports]) for (const key of flat(locale)) assert.ok(String(lookup(locale, key)).trim(), key)
  })

  test("既存の reports キーを上書きせずに登録されている", () => {
    assert.equal(jaCommon.reportFlow, undefined)
    assert.equal(koCommon.reportFlow, undefined)
    assert.ok(jaCommon.reports.title && koCommon.reports.title)
    const i18n = read("i18n/index.js")
    assert.match(i18n, /import jaReports from "\.\/locales\/ja\/reports\.json"/)
    assert.match(i18n, /import koReports from "\.\/locales\/ko\/reports\.json"/)
    assert.match(i18n, /\.\.\.jaCommon,[^}]*\.\.\.jaReports/)
    assert.match(i18n, /\.\.\.koCommon,[^}]*\.\.\.koReports/)
  })

  test("報告機能で使う reportFlow のキーと割当状態ラベルがすべて存在する", () => {
    const keys = new Set()
    for (const [, text] of [...sources(), ["ReportPage.jsx", read("pages/ReportPage.jsx")]]) {
      for (const match of text.matchAll(/["'`](reportFlow\.[A-Za-z0-9_.]+)["'`]/g)) keys.add(match[1])
    }
    assert.ok(keys.size >= 10)
    for (const mode of ["inReview", "approved", "cancelled", "notAllowed"]) keys.add(`reportFlow.mode.${mode}`)
    for (const status of ["ASSIGNED", "IN_REVIEW", "APPROVED", "REJECTED", "CANCELLED"]) keys.add(`reportFlow.assignmentStatus.${status}`)
    for (const key of keys) {
      for (const [name, locale] of [["ja", jaReports], ["ko", koReports]]) assert.ok(lookup(locale, key) !== undefined, `${name}: ${key}`)
    }
  })
})
