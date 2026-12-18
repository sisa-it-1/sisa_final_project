import assert from "node:assert/strict";
import { test } from "node:test";
import { branchSchema } from "../src/features/organization/schemas/branchSchema.js";

test("accepts valid branch data", () => {
  const result = branchSchema.parse({
    name: "新宿店",
    address: "東京都新宿区",
  });

  assert.equal(result.name, "新宿店");
  assert.equal(result.address, "東京都新宿区");
});

test("normalizes branch name", () => {
  const result = branchSchema.parse({
    name: "　新宿店  ",
    address: "",
  });

  assert.equal(result.name, "新宿店");
});

test("rejects empty or whitespace-only branch names", () => {
  for (const name of ["", "   ", "　"]) {
    const result = branchSchema.safeParse({ name, address: "" });

    assert.equal(result.success, false);
    assert.equal(result.error.issues[0].message, "validation.required");
  }
});

test("accepts branch name with 100 characters", () => {
  const result = branchSchema.safeParse({
    name: "店".repeat(100),
    address: "",
  });

  assert.equal(result.success, true);
});

test("rejects branch name longer than 100 characters", () => {
  const result = branchSchema.safeParse({
    name: "店".repeat(101),
    address: "",
  });

  assert.equal(result.success, false);
  assert.equal(result.error.issues[0].message, "validation.branchNameLength");
});

test("accepts empty address", () => {
  const result = branchSchema.safeParse({
    name: "新宿店",
    address: "",
  });

  assert.equal(result.success, true);
});

test("accepts address with 255 characters", () => {
  const result = branchSchema.safeParse({
    name: "新宿店",
    address: "町".repeat(255),
  });

  assert.equal(result.success, true);
});

test("rejects address longer than 255 characters", () => {
  const result = branchSchema.safeParse({
    name: "新宿店",
    address: "町".repeat(256),
  });

  assert.equal(result.success, false);
  assert.equal(
    result.error.issues[0].message,
    "validation.branchAddressLength",
  );
});

test("counts branch name length by Unicode code points", () => {
  const valid = branchSchema.safeParse({
    name: "😀".repeat(100),
    address: "",
  });

  const invalid = branchSchema.safeParse({
    name: "😀".repeat(101),
    address: "",
  });

  assert.equal(valid.success, true);
  assert.equal(invalid.success, false);
});
