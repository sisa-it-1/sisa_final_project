import { z } from "zod"
import { isEmail, passwordError, strip } from "../lib/inputValidation.js"

export const signupSchema = z.object({
  displayName: z.string().transform(strip).pipe(
    // Java @Size counts UTF-16 units, including both halves of a surrogate pair.
    z.string().min(1, "validation.required")
      .refine(value => value.length <= 100, "validation.displayNameLength")
  ),
  email: z.string().transform(value => strip(value).toLowerCase()).pipe(
    z.string().min(1, "validation.required").max(254, "validation.emailLength")
      .refine(isEmail, "validation.email")
  ),
  password: z.string().superRefine((value, ctx) => {
    const message = passwordError(value)
    if (message) ctx.addIssue({ code: "custom", message })
  }),
  passwordConfirmation: z.string().min(1, "validation.required"),
}).refine(values => values.password === values.passwordConfirmation, {
  path: ["passwordConfirmation"],
  message: "validation.passwordMismatch",
})
