import { z } from "zod"
import { credentialsSchema } from "./credentialsSchema.js"

export const verifyEmailSchema = credentialsSchema.extend({
  code: z.string().min(1, "validation.required")
    .regex(/^[0-9]{6}$/, "validation.verificationCode"),
})

export const resendVerificationSchema = credentialsSchema
