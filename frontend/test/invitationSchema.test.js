import assert from "node:assert/strict"
import { test } from "node:test"
import { invitationSchema } from "../src/features/organization/schemas/invitationSchema.js"

function createInput(overrides = {}) {
  return {
    email: "staff@example.com",
    tenantRole: "MEMBER",
    branchId: "1",
    branchRole: "STAFF",
    ...overrides,
  }
}

test("accepts staff invitation", () => {
  const result = invitationSchema.parse(createInput())

  assert.equal(result.tenantRole, "MEMBER")
  assert.equal(result.branchId, "1")
  assert.equal(result.branchRole, "STAFF")
})

test("accepts manager invitation", () => {
  const result = invitationSchema.safeParse(
    createInput({ branchRole: "MANAGER" }),
  )

  assert.equal(result.success, true)
})

test("normalizes invitation email", () => {
  const result = invitationSchema.parse(
    createInput({ email: "  STAFF@EXAMPLE.COM  " }),
  )

  assert.equal(result.email, "staff@example.com")
})

test("rejects empty or whitespace-only email", () => {
  for (const email of ["", "   ", "　"]) {
    const result = invitationSchema.safeParse(createInput({ email }))

    assert.equal(result.success, false)
    assert.equal(result.error.issues[0].message, "validation.required")
  }
})

test("rejects invalid email format", () => {
  const result = invitationSchema.safeParse(
    createInput({ email: "invalid-email" }),
  )

  assert.equal(result.success, false)
  assert.equal(result.error.issues[0].message, "validation.email")
})

test("rejects non-ASCII email", () => {
  const result = invitationSchema.safeParse(
    createInput({ email: "スタッフ@example.com" }),
  )

  assert.equal(result.success, false)
  assert.ok(
    result.error.issues.some(
      issue => issue.message === "validation.invitationEmailAscii",
    ),
  )
})

test("accepts email with 254 characters", () => {
  const email = `${"a".repeat(64)}@${"b".repeat(63)}.${"c".repeat(63)}.${"d".repeat(61)}`

  assert.equal(email.length, 254)

  const result = invitationSchema.safeParse(createInput({ email }))

  assert.equal(result.success, true)
})

test("rejects email longer than 254 characters", () => {
  const email = `${"a".repeat(64)}@${"b".repeat(63)}.${"c".repeat(63)}.${"d".repeat(62)}`

  assert.equal(email.length, 255)

  const result = invitationSchema.safeParse(createInput({ email }))

  assert.equal(result.success, false)
  assert.ok(
    result.error.issues.some(
      issue => issue.message === "validation.emailLength",
    ),
  )
})

test("accepts HQ admin invitation without branch information", () => {
  const result = invitationSchema.parse(
    createInput({
      tenantRole: "HQ_ADMIN",
      branchId: "",
      branchRole: "",
    }),
  )

  assert.equal(result.tenantRole, "HQ_ADMIN")
  assert.equal(result.branchId, null)
  assert.equal(result.branchRole, null)
})

test("removes branch information from HQ admin invitation", () => {
  const result = invitationSchema.parse(createInput({ tenantRole: "HQ_ADMIN" }))

  assert.equal(result.branchId, null)
  assert.equal(result.branchRole, null)
})

test("rejects member invitation without branch ID", () => {
  const result = invitationSchema.safeParse(createInput({ branchId: "" }))

  assert.equal(result.success, false)
  assert.equal(result.error.issues[0].path[0], "branchId")
  assert.equal(result.error.issues[0].message, "validation.required")
})

test("rejects invalid branch ID", () => {
  const result = invitationSchema.safeParse(
    createInput({ branchId: "invalid" }),
  )

  assert.equal(result.success, false)
  assert.equal(result.error.issues[0].path[0], "branchId")
  assert.equal(result.error.issues[0].message, "validation.invalid")
})

test("rejects member invitation without branch role", () => {
  const result = invitationSchema.safeParse(createInput({ branchRole: "" }))

  assert.equal(result.success, false)
  assert.equal(result.error.issues[0].path[0], "branchRole")
  assert.equal(result.error.issues[0].message, "validation.required")
})
