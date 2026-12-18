import { z } from "zod"
import { isEmail, strip } from "../../auth/lib/inputValidation.js"

export const invitationSchema = z
  .object({
    email: z
      .string()
      .transform(value => strip(value).toLowerCase())
      .pipe(
        z
          .string()
          .min(1, "validation.required")
          .max(254, "validation.emailLength")
          .refine(
            value =>
              Array.from(value).every(char => char.codePointAt(0) <= 0x7f),
            "validation.invitationEmailAscii",
          )
          .refine(isEmail, "validation.email"),
      ),

    tenantRole: z.enum(["HQ_ADMIN", "MEMBER"], {
      error: "validation.invalid",
    }),

    branchId: z.string(),

    branchRole: z.enum(["", "MANAGER", "STAFF"], {
      error: "validation.invalid",
    }),
  })
  .superRefine((values, context) => {
    if (values.tenantRole === "MEMBER") {
      if (!values.branchId) {
        context.addIssue({
          code: "custom",
          path: ["branchId"],
          message: "validation.required",
        })
      } else if (!/^[1-9]\d*$/.test(values.branchId)) {
        context.addIssue({
          code: "custom",
          path: ["branchId"],
          message: "validation.invalid",
        })
      }

      if (!values.branchRole) {
        context.addIssue({
          code: "custom",
          path: ["branchRole"],
          message: "validation.required",
        })
      }
    }
  })
  .transform(values => {
    if (values.tenantRole === "HQ_ADMIN") {
      return {
        ...values,
        branchId: null,
        branchRole: null,
      }
    }

    return values
  })
