import { z } from "zod"
import { strip } from "../lib/inputValidation.js"
import { credentialsSchema } from "./credentialsSchema.js"

export const signupSchema = credentialsSchema.extend({
  displayName: z.string().transform(strip).pipe(
    // Java @Size counts UTF-16 units, including both halves of a surrogate pair.
    z.string().min(1, "validation.required")
      .refine(value => value.length <= 100, "validation.displayNameLength")
  ),
  passwordConfirmation: z.string().min(1, "validation.required"),
}).refine(values => values.password === values.passwordConfirmation, {
  path: ["passwordConfirmation"],
  message: "validation.passwordMismatch",
})
