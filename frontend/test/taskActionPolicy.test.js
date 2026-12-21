import assert from "node:assert/strict"
import { test } from "node:test"
import { readFileSync } from "node:fs"
import { canMutateDraft, canChangeAssignment } from "../src/features/task/lib/taskActionPolicy.js"
import { describe } from "node:test"
import { reportSubmitPath, reportHistoryPath } from "../src/features/task/lib/taskActionPolicy.js"

test("draft editing, publication and cancellation follow the current backend policy", () => {
  assert.equal(canMutateDraft("DRAFT"), true)
  for (const status of ["PUBLISHED", "CANCELLED", null, undefined]) assert.equal(canMutateDraft(status), false)
})

test("only assigned assignments can change assignee before server authorization", () => {
  assert.equal(canChangeAssignment("ASSIGNED"), true)
  for (const status of ["IN_REVIEW", "APPROVED", "REJECTED", "CANCELLED", null]) {
    assert.equal(canChangeAssignment(status), false)
  }
})

test("task detail renders the cancel operation for DRAFT and guards its handler", () => {
  const page = readFileSync(new URL("../src/features/task/pages/TaskDetailPage.jsx", import.meta.url), "utf8")
  assert.match(page, /const isDraft = canMutateDraft\(task.status\)/)
  assert.match(page, /if \(blocked \|\| !isDraft \|\| !window.confirm/)
  assert.match(page, /\{isDraft && \(\s*<section className="border-t pt-4">\s*<button type="button" onClick=\{handleCancel\}/)
  assert.doesNotMatch(page, /task.status === "PUBLISHED"/)
})

test("assignment detail hides the assignee form in terminal and review statuses", () => {
  const page = readFileSync(new URL("../src/features/task/pages/AssignmentDetailPage.jsx", import.meta.url), "utf8")
  assert.match(page, /const canChange = canChangeAssignment\(assignment.status\)/)
  assert.match(page, /if \(blocked \|\| !canChange\) return/)
  assert.match(page, /\{canChange && \(\s*<form onSubmit=\{handleSubmit\}/)
})

describe("割当詳細から報告画面へのパス", () => {
  test("canSubmitがtrueなら割当IDとバージョン付きの報告作成パスを返す", () => {
    for (const status of ["ASSIGNED", "REJECTED"]) {
      assert.equal(reportSubmitPath({ id: 12, version: 3, status, canSubmit: true }),
        "/app/reports?assignmentId=12&assignmentVersion=3")
    }
  })

  test("バージョン0と丸め不可能な文字列Long IDをそのまま保持する", () => {
    assert.equal(reportSubmitPath({ id: 7, version: 0, status: "ASSIGNED", canSubmit: true }),
      "/app/reports?assignmentId=7&assignmentVersion=0")
    assert.equal(reportSubmitPath({ id: "9223372036854775807", version: "9007199254740993", status: "ASSIGNED", canSubmit: true }),
      "/app/reports?assignmentId=9223372036854775807&assignmentVersion=9007199254740993")
  })

  test("canSubmitが厳密にtrueでなければ報告作成パスを返さない", () => {
    for (const canSubmit of [false, "true", 1, null, undefined]) {
      assert.equal(reportSubmitPath({ id: 12, version: 3, status: "ASSIGNED", canSubmit }), null)
    }
    for (const assignment of [null, undefined, {}]) assert.equal(reportSubmitPath(assignment), null)
  })

  test("IDまたはバージョンが欠落・非整数なら報告作成パスを返さない", () => {
    const invalid = [null, undefined, 1.5, -1, NaN, Infinity, 2 ** 53, "", " 1", "1.0", "1e3", "-1", "01", "abc", "9223372036854775808", true, {}, []]
    for (const id of [...invalid, 0, "0"]) {
      assert.equal(reportSubmitPath({ id, version: 3, status: "ASSIGNED", canSubmit: true }), null, `id=${String(id)}`)
    }
    for (const version of invalid) {
      assert.equal(reportSubmitPath({ id: 12, version, status: "ASSIGNED", canSubmit: true }), null, `version=${String(version)}`)
    }
  })

  test("審査中・承認・差戻しでは報告履歴パスを返す", () => {
    for (const status of ["IN_REVIEW", "APPROVED", "REJECTED"]) {
      assert.equal(reportHistoryPath({ id: "12", version: 3, status, canSubmit: false }), "/app/reports?assignmentId=12")
    }
  })

  test("割当済み・取消・状態不明またはID不正では報告履歴パスを返さない", () => {
    for (const status of ["ASSIGNED", "CANCELLED", "DRAFT", null, undefined]) {
      assert.equal(reportHistoryPath({ id: 12, version: 3, status }), null)
    }
    for (const id of [null, undefined, 0, 1.5, "abc"]) assert.equal(reportHistoryPath({ id, status: "APPROVED" }), null)
    for (const assignment of [null, undefined]) assert.equal(reportHistoryPath(assignment), null)
  })

  test("割当詳細はLinkで報告作成・再提出・履歴へ遷移する", () => {
    const page = readFileSync(new URL("../src/features/task/pages/AssignmentDetailPage.jsx", import.meta.url), "utf8")
    assert.match(page, /import \{ reportSubmitPath, reportHistoryPath \} from "\.\.\/lib\/taskActionPolicy\.js"/)
    assert.match(page, /const submitPath = reportSubmitPath\(assignment\)/)
    assert.match(page, /const historyPath = submitPath \? null : reportHistoryPath\(assignment\)/)
    assert.match(page, /\{submitPath && \(\s*<Link to=\{submitPath\}/)
    assert.match(page, /t\(assignment\.status === "REJECTED" \? "reportFlow\.mode\.resubmitTitle" : "reportFlow\.mode\.submitTitle"\)/)
    assert.match(page, /\{historyPath && \(\s*<Link className="block underline" to=\{historyPath\}>\s*\{t\("task\.assignment\.historyLink"\)\}/)
    assert.doesNotMatch(page, /\/app\/reports\?/)
  })
})
