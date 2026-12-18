import { z } from "zod"
import { strip } from "../../auth/lib/inputValidation.js"

export const tenantSchema = z.object({
  name: z
    .string()
    .transform(strip)
    .pipe(
      z
        .string()
        .min(1, "validation.required")
        .refine(
          value => Array.from(value).length <= 100,
          "validation.tenantNameLength",
        ),
    ),
})
