import assert from "node:assert/strict"
import { readdirSync, readFileSync } from "node:fs"
import { test } from "node:test"
import { reportQueryScope } from "../src/features/reports/lib/reportQueryScope.js"

const read = path => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8")
const dir = new URL("../src/features/reports/", import.meta.url)
function sources(base = dir) {
  return readdirSync(base, { withFileTypes: true }).flatMap(entry =>
    entry.isDirectory()
      ? sources(new URL(`${entry.name}/`, base))
      : [[entry.name, readFileSync(new URL(entry.name, base), "utf8")]])
}
const reportSources = () => [...sources(), ["ReportPage.jsx", read("pages/ReportPage.jsx")]]

test("ユーザーと選択中の会社がそろわない、または ID が不正なときは報告スコープが無効になる", () => {
  const invalid = [
    undefined, null, {}, { userId: 1 }, { tenantId: "7" }, { userId: 1, tenantId: null },
    { userId: 0, tenantId: "7" }, { userId: 1, tenantId: "07" }, { userId: 1, tenantId: 1.5 },
    { userId: 1, tenantId: 2 ** 53 }, { userId: 1, tenantId: "9223372036854775808" },
    { userId: 1, tenantId: { id: 7 } },
  ]
  for (const context of invalid) {
    const scope = reportQueryScope(context)
    assert.equal(scope.ready, false, JSON.stringify(context))
    assert.deepEqual(scope.baseKey, ["reports", null, null])
  }
})

test("報告のクエリキーはユーザーと会社ごとに分かれ、添付画像のキーにも会社が含まれる", () => {
  const a = reportQueryScope({ userId: 1, tenantId: "7" })
  const b = reportQueryScope({ userId: 1, tenantId: "8" })
  const c = reportQueryScope({ userId: 2, tenantId: "7" })
  assert.equal(a.ready, true)
  assert.deepEqual(a.baseKey, ["reports", "1", "7"])
  assert.deepEqual(a.historyKey("12", 0), ["reports", "1", "7", "history", "12", 0])
  assert.deepEqual(a.detailKey(5), ["reports", "1", "7", "detail", 5])
  assert.deepEqual(a.attachmentKey(9), ["reports", "1", "7", "attachment", 9])
  assert.deepEqual(a.queueKey("", 0), ["reports", "1", "7", "queue", "", 0])
  for (const other of [b, c]) {
    assert.notDeepEqual(a.baseKey, other.baseKey)
    assert.notDeepEqual(a.historyKey("12", 0), other.historyKey("12", 0))
    assert.notDeepEqual(a.detailKey(5), other.detailKey(5))
    assert.notDeepEqual(a.attachmentKey(9), other.attachmentKey(9))
    assert.notDeepEqual(a.queueKey("", 0), other.queueKey("", 0))
  }
  // 最大の Long 値も精度を失わずに扱う
  assert.equal(reportQueryScope({ userId: "9223372036854775807", tenantId: "9223372036854775807" }).ready, true)
})

test("業務報告のルートは TenantRequired の下に一つだけあり、メニューのリンクは変わらない", () => {
  const router = read("app/router/router.jsx")
  assert.match(router, /Component: TenantRequired,\s*children: \[\{ path: "app\/reports", Component: ReportPage \}\]/)
  assert.equal(router.match(/path: "app\/reports"/g).length, 1)
  assert.match(router, /\{ to: "\/app\/reports", labelKey: "reports\.title", icon: ClipboardList \}/)
})

test("会社を切り替えると TenantRequired と報告画面の各領域が作り直される", () => {
  const controls = read("features/organization/components/OrganizationPageControls.jsx")
  assert.match(controls, /<Outlet key=\{tenantId\} context=\{\{ userId: user\.userId, tenantId \}\} \/>/)
  const page = read("pages/ReportPage.jsx")
  const keys = [...page.matchAll(/key=\{JSON\.stringify\(\[([^\]]*)\]\)\}/g)].map(match => match[1])
  assert.equal(keys.length, 3)
  for (const key of keys) assert.match(key, /^scope\.userId, scope\.tenantId\b/)
})

test("報告画面は検証済みの outlet context だけを使い、会社を URL や認証状態から決めない", () => {
  const page = read("pages/ReportPage.jsx")
  assert.match(page, /const context = useOutletContext\(\)/)
  assert.match(page, /const scope = reportQueryScope\(context\)/)
  assert.match(page, /if \(!scope\.ready\) return null/)
  assert.doesNotMatch(page, /useAuth|params\.get\("tenantId"\)|setTenantId|\/tenants\/me/)
  for (const [name, text] of sources()) {
    assert.doesNotMatch(text, /useAuth|tenant-context|localStorage|sessionStorage|from "axios"/, name)
  }
})

test("報告のクエリはすべてスコープのキーを使い、会社未選択では API を呼ばない", () => {
  let queries = 0
  for (const [name, text] of reportSources()) {
    // 会社を含まない旧形式のキーや全体の無効化を残さない(キーの定義元は除く)
    if (name !== "reportQueryScope.js") assert.doesNotMatch(text, /\["reports",/, name)
    assert.doesNotMatch(text, /queryKey:\s*\["reports"\]/, name)
    for (const match of text.matchAll(/useQuery\(\{([\s\S]*?)\n {2}\}\)/g)) {
      queries += 1
      assert.match(match[1], /queryKey: scope\.(historyKey|detailKey|attachmentKey|queueKey)\(/, name)
      assert.match(match[1], /enabled: scope\.ready\b/, name)
    }
  }
  // 割当詳細の最新報告（AssignmentReportSection）が報告履歴 1 ページ目と同じキーを共有する 1 件を含む
  assert.equal(queries, 5)
  const section = read("features/reports/components/AssignmentReportSection.jsx")
  assert.match(section, /queryKey: scope\.historyKey\(assignmentId, 0\)/)
})

test("提出・承認・却下後の無効化はクリック時点のユーザーと会社のキーだけを対象にする", () => {
  const submit = read("features/reports/components/ReportSubmitForm.jsx")
  const review = read("features/reports/components/ReportReviewActions.jsx")
  for (const text of [submit, review]) {
    assert.match(text, /const reportsKey = scope\.baseKey/)
    assert.match(text, /invalidateQueries\(\{\s*queryKey: reportsKey,\s*\}\)/)
    assert.equal(text.match(/invalidateQueries/g).length, 1)
  }
  // 画面が消えた後(会社切り替え後)に遅れて届いた結果で状態や画面を更新しないよう、
  // 成功・失敗処理は mutate 呼び出し単位のコールバックに置く
  const options = review.match(/useMutation\(\{([\s\S]*?)\n {2}\}\)/)[1]
  assert.doesNotMatch(options, /onSuccess|onError|onSettled/)
  assert.match(review, /mutation\.mutate\(\s*\{ reject, rejectReason: reason\.trim\(\) \},\s*\{\s*onSuccess\(\)/)
  const submitOptions = submit.match(/useMutation\(\{([\s\S]*?)\n {2}\}\)/)[1]
  assert.doesNotMatch(submitOptions, /onSuccess|onError|onSettled/)
  for (const text of [submit, review]) assert.match(text, /!scope\.ready\) return/)
})
