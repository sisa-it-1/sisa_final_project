import assert from "node:assert/strict"
import { test } from "node:test"
import {
  communityContext,
  isSameContext,
  resultInContext,
} from "../src/features/community/lib/communityContext.js"

const user = { userId: "10" }

test("is ready only after a tenant is selected", () => {
  assert.equal(communityContext({ user, scope: "TENANT", tenantId: "5" }).ready, true)
  assert.equal(communityContext({ user, scope: "ACCOUNT", tenantId: null }).ready, false)
  assert.equal(communityContext({ user, scope: "TENANT", tenantId: null }).ready, false)
  assert.equal(communityContext({ user, scope: "TENANT", tenantId: "" }).ready, false)
  assert.equal(communityContext({ user: null, scope: "TENANT", tenantId: "5" }).ready, false)
  assert.equal(communityContext().ready, false)
})

test("puts the user and the tenant into the key", () => {
  assert.deepEqual(communityContext({ user, scope: "TENANT", tenantId: 5 }).base, [
    "community",
    "10",
    "5",
    null,
  ])
  assert.deepEqual(communityContext({ user, scope: "TENANT", tenantId: "5" }, "empty").base, [
    "community",
    "10",
    "5",
    "empty",
  ])
})

test("does not put a tenant into the key before it is selected", () => {
  assert.deepEqual(communityContext({ user, scope: "ACCOUNT", tenantId: "5" }).base, [
    "community",
    "10",
    null,
    null,
  ])
})

test("uses different keys for different tenants and users", () => {
  const a = communityContext({ user, scope: "TENANT", tenantId: "5" }).base
  const b = communityContext({ user, scope: "TENANT", tenantId: "6" }).base
  const other = communityContext({ user: { userId: "11" }, scope: "TENANT", tenantId: "5" }).base

  assert.equal(isSameContext(a, b), false)
  assert.equal(isSameContext(a, other), false)
  assert.equal(isSameContext(a, [...a]), true)
})

test("treats a missing context as different", () => {
  const a = communityContext({ user, scope: "TENANT", tenantId: "5" }).base

  assert.equal(isSameContext(undefined, a), false)
  assert.equal(isSameContext(a, null), false)
  assert.equal(isSameContext(["community"], a), false)
})

// 翻訳の状態（useMutation の結果）を作る
function translation(context, requestId, overrides = {}) {
  return {
    variables: { targetLanguage: "ko", context, requestId },
    data: { postId: "1", translatedTitle: "翻訳" },
    error: null,
    isError: false,
    isPending: false,
    ...overrides,
  }
}

const hidden = { data: undefined, error: null, isError: false, isPending: false }

test("shows the result of the latest request in the current tenant", () => {
  const tenantA = communityContext({ user, scope: "TENANT", tenantId: "5" }).base
  const requestId = {}
  const state = translation(tenantA, requestId)

  assert.deepEqual(resultInContext(state, { context: tenantA, requestId }, tenantA).data, state.data)
})

test("hides an older request in the same tenant", () => {
  const tenantA = communityContext({ user, scope: "TENANT", tenantId: "5" }).base
  const first = {}
  const second = {}

  // 1回目の結果が、2回目を送った後に届いた場合
  assert.deepEqual(
    resultInContext(translation(tenantA, first), { context: tenantA, requestId: second }, tenantA),
    hidden,
  )
  // 2回目の結果は表示する
  assert.equal(
    resultInContext(translation(tenantA, second), { context: tenantA, requestId: second }, tenantA)
      .data.translatedTitle,
    "翻訳",
  )
})

test("hides a request from another tenant", () => {
  const tenantA = communityContext({ user, scope: "TENANT", tenantId: "5" }).base
  const tenantB = communityContext({ user, scope: "TENANT", tenantId: "6" }).base
  const requestId = {}
  const state = translation(tenantA, requestId)

  // A社で送った翻訳の結果が、B社に切り替えた後に届いた場合
  assert.deepEqual(resultInContext(state, { context: tenantA, requestId }, tenantB), hidden)
})

test("hides a request from before switching A to B and back to A", () => {
  const tenantA = communityContext({ user, scope: "TENANT", tenantId: "5" }).base
  const requestId = {}
  const state = translation(tenantA, requestId)

  // 会社を切り替えると latest は null に戻る。A社に戻っても前の要求は表示しない
  assert.deepEqual(resultInContext(state, null, tenantA), hidden)
})

test("hides an error and a pending state that are not from the latest request", () => {
  const tenantA = communityContext({ user, scope: "TENANT", tenantId: "5" }).base
  const tenantB = communityContext({ user, scope: "TENANT", tenantId: "6" }).base
  const old = {}
  const latest = {}
  const failure = translation(tenantA, old, {
    data: undefined,
    error: new Error("failed"),
    isError: true,
  })
  const pending = translation(tenantA, old, { data: undefined, isPending: true })

  assert.equal(resultInContext(failure, { context: tenantA, requestId: old }, tenantA).isError, true)
  assert.deepEqual(resultInContext(failure, { context: tenantA, requestId: latest }, tenantA), hidden)
  assert.deepEqual(resultInContext(failure, { context: tenantA, requestId: old }, tenantB), hidden)
  assert.equal(resultInContext(pending, { context: tenantA, requestId: old }, tenantA).isPending, true)
  assert.deepEqual(resultInContext(pending, { context: tenantA, requestId: latest }, tenantA), hidden)
})

test("shows nothing before a translation is requested", () => {
  const tenantA = communityContext({ user, scope: "TENANT", tenantId: "5" }).base

  assert.deepEqual(resultInContext({ variables: undefined }, null, tenantA), hidden)
})