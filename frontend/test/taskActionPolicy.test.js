import assert from "node:assert/strict"
import { test } from "node:test"
import { readFileSync } from "node:fs"
import { canMutateDraft, canChangeAssignment } from "../src/features/task/lib/taskActionPolicy.js"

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
