import assert from "node:assert/strict"
import test from "node:test"
import { extractInvitationToken } from "../src/features/organization/lib/invitationToken.js"

test("extracts invitation token from URL fragment", () => {
  const token = `mock_${"a".repeat(38)}`

  const result = extractInvitationToken(`#token=${token}`)

  assert.equal(result, token)
})

test("rejects missing URL fragment", () => {
  assert.equal(extractInvitationToken(""), null)
  assert.equal(extractInvitationToken(null), null)
  assert.equal(extractInvitationToken(undefined), null)
})

test("rejects fragment without token", () => {
  assert.equal(extractInvitationToken("#other=value"), null)
})

test("rejects empty invitation token", () => {
  assert.equal(extractInvitationToken("#token="), null)
})

test("rejects duplicate token parameters", () => {
  const result = extractInvitationToken("#token=first&token=second")

  assert.equal(result, null)
})

test("rejects token outside URL fragment", () => {
  assert.equal(extractInvitationToken("?token=abc123"), null)

  assert.equal(extractInvitationToken("token=abc123"), null)
})

test("extracts token alongside other fragment parameters", () => {
  const result = extractInvitationToken("#source=mail&token=abc123")

  assert.equal(result, "abc123")
})
