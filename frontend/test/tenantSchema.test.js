import assert from "node:assert/strict"
import test from "node:test"
import { tenantSchema } from "../src/features/organization/schemas/tenantSchema.js"

test("accepts valid tenant name", () => {
  const result = tenantSchema.safeParse({
    name: "株式会社つなぐ",
  })

  assert.equal(result.success, true)
  assert.equal(result.data.name, "株式会社つなぐ")
})

test("normalizes tenant name", () => {
  const result = tenantSchema.safeParse({
    name: "  株式会社つなぐ  ",
  })

  assert.equal(result.success, true)
  assert.equal(result.data.name, "株式会社つなぐ")
})

test("normalizes full-width whitespace", () => {
  const result = tenantSchema.safeParse({
    name: "\u3000株式会社つなぐ\u3000",
  })

  assert.equal(result.success, true)
  assert.equal(result.data.name, "株式会社つなぐ")
})

test("rejects empty or whitespace-only tenant names", () => {
  for (const name of ["", "   ", "\t\n", "\u3000"]) {
    const result = tenantSchema.safeParse({ name })

    assert.equal(result.success, false)
    assert.equal(result.error.issues[0].message, "validation.required")
  }
})

test("rejects null tenant name", () => {
  const result = tenantSchema.safeParse({
    name: null,
  })

  assert.equal(result.success, false)
})

test("accepts tenant name with one character", () => {
  const result = tenantSchema.safeParse({
    name: "A",
  })

  assert.equal(result.success, true)
})

test("accepts tenant name with 100 characters", () => {
  const result = tenantSchema.safeParse({
    name: "あ".repeat(100),
  })

  assert.equal(result.success, true)
})

test("rejects tenant name longer than 100 characters", () => {
  const result = tenantSchema.safeParse({
    name: "あ".repeat(101),
  })

  assert.equal(result.success, false)
  assert.equal(result.error.issues[0].message, "validation.tenantNameLength")
})

test("validates tenant name length after normalization", () => {
  const name = "あ".repeat(100)

  const result = tenantSchema.safeParse({
    name: `  ${name}  `,
  })

  assert.equal(result.success, true)
  assert.equal(result.data.name, name)
})

test("counts tenant name length by Unicode code points", () => {
  const valid = tenantSchema.safeParse({
    name: "😀".repeat(100),
  })

  const invalid = tenantSchema.safeParse({
    name: "😀".repeat(101),
  })

  assert.equal(valid.success, true)
  assert.equal(invalid.success, false)
  assert.equal(invalid.error.issues[0].message, "validation.tenantNameLength")
})
