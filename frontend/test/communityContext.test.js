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

test("shows a translation only for the tenant it was requested in", () => {
  const tenantA = communityContext({ user, scope: "TENANT", tenantId: "5" }).base
  const tenantB = communityContext({ user, scope: "TENANT", tenantId: "6" }).base
  const success = {
    variables: { targetLanguage: "ko", context: tenantA },
    data: { postId: "1", translatedTitle: "A社の翻訳" },
    error: null,
    isError: false,
    isPending: false,
  }

  assert.deepEqual(resultInContext(success, tenantA).data, success.data)

  // A社で呼んだ翻訳の結果が、B社に切り替えた後に届いた場合
  assert.deepEqual(resultInContext(success, tenantB), {
    data: undefined,
    error: null,
    isError: false,
    isPending: false,
  })
})

test("hides an error and a pending request from another tenant", () => {
  const tenantA = communityContext({ user, scope: "TENANT", tenantId: "5" }).base
  const tenantB = communityContext({ user, scope: "TENANT", tenantId: "6" }).base
  const failure = {
    variables: { targetLanguage: "ko", context: tenantA },
    data: undefined,
    error: new Error("failed"),
    isError: true,
    isPending: false,
  }
  const pending = { ...failure, error: null, isError: false, isPending: true }

  assert.equal(resultInContext(failure, tenantA).isError, true)
  assert.equal(resultInContext(failure, tenantB).isError, false)
  assert.equal(resultInContext(failure, tenantB).error, null)
  assert.equal(resultInContext(pending, tenantA).isPending, true)
  assert.equal(resultInContext(pending, tenantB).isPending, false)
})

test("shows nothing before a translation is requested", () => {
  const tenantA = communityContext({ user, scope: "TENANT", tenantId: "5" }).base

  assert.deepEqual(resultInContext({ variables: undefined }, tenantA), {
    data: undefined,
    error: null,
    isError: false,
    isPending: false,
  })
})