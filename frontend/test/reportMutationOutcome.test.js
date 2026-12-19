import assert from "node:assert/strict"
import { readdirSync, readFileSync } from "node:fs"
import { describe, test } from "node:test"
import { QueryClient } from "@tanstack/react-query"
import {
  classifyReportFailure,
  createActionGate,
  decideReviewRecheck,
  decideSubmitRecheck,
  getReportErrorKey,
} from "../src/features/reports/lib/reportMutationOutcome.js"
import {
  assignmentDetailKey,
  recheckQuery,
  refreshActive,
} from "../src/features/reports/lib/reportAssignmentFlow.js"
import { taskQueryScope } from "../src/features/task/lib/taskQueryScope.js"
import jaReports from "../src/i18n/locales/ja/reports.json" with { type: "json" }
import koReports from "../src/i18n/locales/ko/reports.json" with { type: "json" }

const read = path => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8")
const component = name => read(`features/reports/components/${name}.jsx`)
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
// 関数宣言の本体(次のトップレベル宣言まで)を取り出す
function block(text, start) {
  const from = text.indexOf(start)
  assert.ok(from >= 0, start)
  const rest = text.slice(from + start.length)
  const end = rest.search(/\n {2}(async )?function |\n {2}return \(/)
  return rest.slice(0, end < 0 ? undefined : end)
}

const failure = (kind, extra = {}) => ({ kind, status: null, code: null, ...extra })

describe("書き込み失敗の分類", () => {
  test("送信前の取り消しは cancelled、送信後の取り消しはエラー表示なしの再確認になる", () => {
    assert.equal(classifyReportFailure(failure("cancelled", { dispatched: false })), "cancelled")
    assert.equal(classifyReportFailure(failure("cancelled")), "cancelled")
    assert.equal(classifyReportFailure(failure("cancelled", { dispatched: true })), "recheck")
  })

  test("409 は状態の衝突と添付の衝突に分かれる", () => {
    assert.equal(classifyReportFailure(failure("http", { status: 409, code: "RPT_STATE_CONFLICT", dispatched: true })), "conflict")
    assert.equal(classifyReportFailure(failure("http", { status: 409, code: "TASK_VERSION_CONFLICT", dispatched: true })), "conflict")
    assert.equal(classifyReportFailure(failure("http", { status: 409, code: null, dispatched: true })), "conflict")
    assert.equal(classifyReportFailure(failure("http", { status: 409, code: "RPT_ATTACHMENT_CONFLICT", dispatched: true })), "attachmentConflict")
  })

  test("送信後に応答がない・タイムアウト・5xx は結果不明として扱う", () => {
    for (const error of [
      failure("timeout", { dispatched: true }),
      failure("network", { dispatched: true }),
      failure("unknown", { dispatched: true }),
      failure("http", { status: 500, dispatched: true }),
      failure("http", { status: 502, dispatched: true }),
      failure("http", { status: 503, code: "RPT_STORAGE_UNAVAILABLE", dispatched: true }),
    ]) {
      assert.equal(classifyReportFailure(error), "uncertain", JSON.stringify(error))
    }
  })

  test("送信していない失敗と、処理されなかったことが確かな 4xx は failed になる", () => {
    for (const error of [
      failure("network", { dispatched: false }),
      failure("timeout", { dispatched: false }),
      failure("authentication", { status: 401, dispatched: true }),
      failure("forbidden", { status: 403, code: "RPT_FORBIDDEN", dispatched: true }),
      failure("http", { status: 404, code: "RPT_NOT_FOUND", dispatched: true }),
      failure("validation", { status: 400, code: "COMMON_VALIDATION_FAILED", dispatched: true }),
      failure("http", { status: 413, code: "RPT_FILE_TOO_LARGE", dispatched: true }),
      failure("http", { status: 415, code: "RPT_FILE_TYPE_UNSUPPORTED", dispatched: true }),
      failure("rateLimit", { status: 429, dispatched: true }),
    ]) {
      assert.equal(classifyReportFailure(error), "failed", JSON.stringify(error))
    }
  })

  test("報告のエラーコードは reportFlow の文言に、それ以外は共通の文言に対応する", () => {
    for (const code of ["RPT_STATE_CONFLICT", "RPT_ATTACHMENT_CONFLICT", "RPT_FILE_INVALID", "RPT_FILE_TOO_LARGE",
      "RPT_FILE_TYPE_UNSUPPORTED", "RPT_STORAGE_UNAVAILABLE", "RPT_FORBIDDEN", "RPT_NOT_FOUND"]) {
      assert.equal(getReportErrorKey({ code }), `reportFlow.errors.${code}`)
    }
    assert.equal(getReportErrorKey({ kind: "timeout" }), "errors.timeout")
    assert.equal(getReportErrorKey({ status: 409, code: "TASK_VERSION_CONFLICT" }).startsWith("reportFlow."), false)
  })
})

describe("再取得による結果の判定", () => {
  const before = { status: "ASSIGNED", version: 3 }

  test("提出: 再取得に失敗すれば unknown、確認中・承認済みなら提出済み", () => {
    assert.equal(decideSubmitRecheck(before, null), "unknown")
    assert.equal(decideSubmitRecheck(before, { status: "IN_REVIEW", version: 4 }), "submitted")
    assert.equal(decideSubmitRecheck(before, { status: "APPROVED", version: 5 }), "submitted")
  })

  test("提出: 状態と version が変わらなければ未提出、それ以外の変化は衝突として扱う", () => {
    assert.equal(decideSubmitRecheck(before, { status: "ASSIGNED", version: 3 }), "notSubmitted")
    assert.equal(decideSubmitRecheck(before, { status: "ASSIGNED", version: "3" }), "notSubmitted")
    assert.equal(decideSubmitRecheck(before, { status: "ASSIGNED", version: 4 }), "changed")
    assert.equal(decideSubmitRecheck(before, { status: "CANCELLED", version: 4 }), "changed")
    assert.equal(decideSubmitRecheck({ status: "REJECTED", version: 6 }, { status: "REJECTED", version: 6 }), "notSubmitted")
  })

  test("承認・却下: 処理済み・未処理・変化あり・不明を区別する", () => {
    const report = { status: "SUBMITTED", version: 1 }
    assert.equal(decideReviewRecheck(report, null), "unknown")
    assert.equal(decideReviewRecheck(report, { status: "APPROVED", version: 2 }), "processed")
    assert.equal(decideReviewRecheck(report, { status: "REJECTED", version: 2 }), "processed")
    assert.equal(decideReviewRecheck(report, { status: "SUBMITTED", version: 1 }), "notProcessed")
    assert.equal(decideReviewRecheck(report, { status: "SUBMITTED", version: 2 }), "changed")
  })
})

describe("二重実行の防止", () => {
  test("進行中は二度目の開始を拒み、解除後は再び開始できる", () => {
    const gate = createActionGate()
    assert.equal(gate.busy, false)
    assert.equal(gate.enter(), true)
    assert.equal(gate.busy, true)
    assert.equal(gate.enter(), false)
    assert.equal(gate.enter(), false)
    gate.leave()
    assert.equal(gate.enter(), true)
  })

  test("提出・アップロード・削除・承認・却下はすべて同期ゲートを通り、実行中はボタンを無効にする", () => {
    const form = component("ReportSubmitForm")
    assert.match(form, /const \[gate\] = useState\(\(\) => createActionGate\(\)\)/)
    const run = block(form, "function run(action, onSuccess, onFailure) {")
    assert.match(run, /if \(!gate\.enter\(\)\) return/)
    for (const name of ["handleUpload", "handleDelete", "handleSubmit"]) {
      assert.match(block(form, `function ${name}(`), /\brun\(/, name)
    }
    assert.match(form, /disabled=\{busy \|\| locked\}/)
    assert.match(form, /disabled=\{!canSubmit \|\| busy\}/)
    assert.match(form, /const busy = mutation\.isPending \|\| phase === "checking"/)

    const review = component("ReportReviewActions")
    assert.match(review, /const \[gate\] = useState\(\(\) => createActionGate\(\)\)/)
    const handle = block(review, "function handleReview(reject) {")
    assert.match(handle, /if \(busy \|\| locked \|\| !scope\.ready\) return/)
    assert.ok(handle.indexOf("if (!gate.enter()) return") < handle.indexOf("mutation.mutate("))
    assert.match(review, /disabled=\{busy \|\| locked\}/)
  })
})

describe("自動再送の禁止", () => {
  test("失敗・再確認の処理から提出・承認・却下を再び送らない", () => {
    const form = component("ReportSubmitForm")
    const review = component("ReportReviewActions")
    for (const [name, text, confirm] of [
      ["ReportSubmitForm", form, "confirmSubmission"],
      ["ReportReviewActions", review, "confirmReview"],
    ]) {
      const check = block(text, `async function ${confirm}(`)
      const recheck = block(text, "function handleRecheck(")
      for (const body of [check, recheck]) {
        assert.doesNotMatch(body, /submitReport|approveReport|rejectReport|mutate\(|\brun\(/, name)
      }
      // 確認処理は再取得だけを行い、「再確認」ボタンはその確認処理だけを呼ぶ
      assert.match(check, /recheckQuery\(queryClient/, name)
      assert.match(recheck, new RegExp(`\\b${confirm}\\(`), name)
    }
    // 失敗時の処理(onError 以降)でも送信 API を呼ばない
    const submitFailure = block(form, "function handleSubmit(event) {").split("(error, outcome) => {")[1]
    assert.doesNotMatch(submitFailure, /submitReport|\brun\(|mutate\(/)
    const reviewFailure = block(review, "function handleReview(reject) {").split("onError(error) {")[1]
    assert.doesNotMatch(reviewFailure, /approveReport|rejectReport|mutate\(/)
    assert.equal(form.match(/submitReport\(/g).length, 1)
    assert.equal(review.match(/approveReport\(/g).length, 1)
    assert.equal(review.match(/rejectReport\(/g).length, 1)
  })

  test("409 では最新状態を再取得し、入力した本文と写真を消さない", () => {
    const form = component("ReportSubmitForm")
    const failurePath = block(form, "function handleSubmit(event) {").split("(error, outcome) => {")[1]
    assert.match(failurePath, /outcome === "conflict" \|\| outcome === "attachmentConflict"/)
    assert.match(failurePath, /recheckQuery\(queryClient, detailKey\)/)
    assert.doesNotMatch(failurePath, /setMemo|setPhotos\(\[\]\)/)
    assert.doesNotMatch(block(form, "async function confirmSubmission("), /setMemo|setPhotos/)
    // 提出フォームは割当 ID で固定され、再取得で version が変わっても作り直されない
    assert.match(component("ReportAssignmentPanel"), /<ReportSubmitForm\s+key=\{assignment\.id\}/)
  })

  test("結果が確かめられないときはロックしたまま「再確認」だけを出す", () => {
    for (const name of ["ReportSubmitForm", "ReportReviewActions"]) {
      const text = component(name)
      assert.match(text, /const locked = phase !== "idle"/, name)
      assert.match(text, /setPhase\("unknown"\)/, name)
      assert.match(text, /\{phase === "unknown" && \(\s*<Button[\s\S]*?onClick=\{handleRecheck\}/, name)
      assert.match(text, /if \(!alive\.current\) return/, name)
    }
  })

  test("提出済みの判定文言は誰が提出したかを断定しない", () => {
    assert.match(component("ReportSubmitForm"), /"reportFlow\.outcome\.alreadySubmitted"/)
    assert.equal(koReports.reportFlow.outcome.alreadySubmitted.startsWith("이 할당은 이미 제출된 상태입니다"), true)
    assert.equal(jaReports.reportFlow.outcome.alreadySubmitted.startsWith("この割当はすでに提出済みの状態です"), true)
    for (const text of [koReports.reportFlow.outcome.alreadySubmitted, jaReports.reportFlow.outcome.alreadySubmitted]) {
      assert.doesNotMatch(text, /당신|본인|다른 사용자|あなた|ご自身|ほかの利用者/)
    }
  })
})

describe("アップロード・削除失敗からの復帰", () => {
  test("アップロード失敗では一覧に追加せず、結果不明なら一時ファイルが残る可能性を案内する", () => {
    const upload = block(component("ReportSubmitForm"), "function handleUpload(event) {")
    const failurePath = upload.split("(error, outcome) => {")[1]
    assert.doesNotMatch(failurePath, /setPhotos/)
    assert.match(failurePath, /"reportFlow\.outcome\.uploadUncertain"/)
    assert.match(koReports.reportFlow.outcome.uploadUncertain, /임시 파일/)
    assert.match(jaReports.reportFlow.outcome.uploadUncertain, /一時ファイル/)
  })

  test("削除で 404 なら一覧から外し、409 や結果不明なら一覧に残す", () => {
    const remove = block(component("ReportSubmitForm"), "function handleDelete(id) {")
    const failurePath = remove.split("(error, outcome) => {")[1]
    assert.match(failurePath, /if \(error\.status === 404\) \{\s*remove\(\)/)
    assert.equal(failurePath.match(/remove\(\)/g).length, 1)
    assert.match(failurePath, /"reportFlow\.outcome\.deleteUncertain"/)
  })

  test("画面から離れても自動で添付を削除しない", () => {
    const form = component("ReportSubmitForm")
    const effect = form.match(/useEffect\(\(\) => \{\s*alive\.current = true[\s\S]*?\}, \[\]\)/)[0]
    assert.doesNotMatch(effect, /deleteAttachment/)
    assert.equal(form.match(/deleteAttachment\(/g).length, 1)
  })
})

describe("取り消された応答の表示", () => {
  test("取り消された取得はエラー文言なしの再読み込みボタンで表示する", () => {
    const fallback = component("ReportQueryFallback")
    assert.match(fallback, /if \(query\.error\?\.kind === "cancelled"\) \{[\s\S]*?t\("reportFlow\.reload"\)[\s\S]*?\}\s*return \(\s*<ErrorState/)
    const cancelled = fallback.split('if (query.error?.kind === "cancelled") {')[1].split("return (\n    <ErrorState")[0]
    assert.doesNotMatch(cancelled, /ErrorState|getReportErrorKey|errors\./)
  })

  test("報告の取得エラーはすべて共通のフォールバックを通る", () => {
    for (const [name, text] of sources()) {
      if (name === "ReportQueryFallback.jsx") continue
      assert.doesNotMatch(text, /<ErrorState/, name)
    }
    for (const name of ["ReportAssignmentPanel", "ReportHistory", "ReportDetail", "ReportReviewQueue"]) {
      assert.match(component(name), /<ReportQueryFallback query=\{query\}/, name)
    }
  })
})

describe("再取得の補助関数", () => {
  test("割当詳細キーは task の useAssignment と同じ構成で、会社未選択なら null", () => {
    const context = { userId: 1, tenantId: "7" }
    assert.deepEqual(assignmentDetailKey(context, "12"), [...taskQueryScope(context).assignmentsKey, "detail", "12"])
    assert.equal(assignmentDetailKey({ userId: 1 }, "12"), null)
    assert.equal(read("features/task/hooks/useAssignmentQueries.js").includes('queryKey: [...assignmentsKey, "detail", assignmentId]'), true)
  })

  test("今回の取得に成功したときだけ最新データを返し、失敗・対象なしは null", async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const key = ["assignments", 1, "7", "detail", "12"]
    let version = 3
    let fail = false
    await client.fetchQuery({
      queryKey: key,
      queryFn: async () => {
        if (fail) throw new Error("boom")
        return { status: "ASSIGNED", version }
      },
    })
    version = 4
    assert.deepEqual(await recheckQuery(client, key), { status: "ASSIGNED", version: 4 })
    fail = true
    assert.equal(await recheckQuery(client, key), null)
    assert.equal(await recheckQuery(client, ["assignments", 1, "8", "detail", "12"]), null)
    assert.equal(await recheckQuery(client, null), null)
    client.clear()
  })

  test("指定したキーの表示中クエリだけを取り直す", async () => {
    const calls = []
    await refreshActive({ refetchQueries: filters => { calls.push(filters); return Promise.resolve() } }, [["reports", "1", "7"]])
    assert.deepEqual(calls, [{ queryKey: ["reports", "1", "7"], type: "active" }])
  })
})

describe("C 段階の翻訳", () => {
  test("日本語と韓国語のキーが一致し、使用中の reportFlow キーがすべて存在する", () => {
    assert.deepEqual(flat(jaReports).sort(), flat(koReports).sort())
    const keys = new Set()
    for (const [, text] of sources()) {
      for (const match of text.matchAll(/["'`](reportFlow\.[A-Za-z0-9_.]+)["'`]/g)) keys.add(match[1])
    }
    for (const code of ["RPT_STATE_CONFLICT", "RPT_ATTACHMENT_CONFLICT", "RPT_FILE_INVALID", "RPT_FILE_TOO_LARGE",
      "RPT_FILE_TYPE_UNSUPPORTED", "RPT_STORAGE_UNAVAILABLE", "RPT_FORBIDDEN", "RPT_NOT_FOUND"]) {
      keys.add(`reportFlow.errors.${code}`)
    }
    for (const key of keys) {
      if (key.endsWith(".")) continue
      for (const [name, locale] of [["ja", jaReports], ["ko", koReports]]) {
        assert.ok(typeof lookup(locale, key) === "string" && lookup(locale, key).trim(), `${name}: ${key}`)
      }
    }
  })
})
