import { z } from "zod"
import { isEmail, passwordError, strip } from "../lib/inputValidation.js"

export const credentialsSchema = z.object({
  email: z.string().transform(value => strip(value).toLowerCase()).pipe(
    z.string().min(1, "validation.required").max(254, "validation.emailLength")
      .refine(isEmail, "validation.email")
  ),
  password: z.string().superRefine((value, ctx) => {
    const message = passwordError(value)
    if (message) ctx.addIssue({ code: "custom", message })
  }),
})
