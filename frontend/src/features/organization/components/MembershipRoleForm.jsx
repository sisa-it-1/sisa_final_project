import { useRef } from "react"
import { useTranslation } from "react-i18next"
import { useForm } from "react-hook-form"
import { zodResolver } from "@hookform/resolvers/zod"
import { z } from "zod"
import { FieldError } from "@/components/common/FieldError"
import { FormField } from "@/components/common/FormField"
import { Button } from "@/components/ui/button"
import { nativeSelectClassName } from "@/components/ui/nativeSelect"

const tenantRoles = ["HQ_ADMIN", "MEMBER"]
const branchRoles = ["MANAGER", "STAFF"]
const statuses = ["ACTIVE", "INACTIVE"]

const tenantSchema = z.object({
  role: z.enum(tenantRoles, { error: "validation.invalid" }),
  status: z.enum(statuses, { error: "validation.invalid" }),
})

const branchSchema = z.object({
  role: z.enum(branchRoles, { error: "validation.invalid" }),
  status: z.enum(statuses, { error: "validation.invalid" }),
})

const errorKeys = {
  NOT_FOUND: "notFound.description",
  INVALID_VALUES: "validation.invalid",
  LAST_ACTIVE_HQ_ADMIN: "organization.members.edit.errors.lastActiveHqAdmin",
  MEMBERSHIP_INACTIVE: "organization.members.edit.errors.membershipInactive",
  BRANCH_NOT_FOUND: "organization.members.edit.errors.branchNotFound",
}

const selectClassName = nativeSelectClassName

export function MembershipRoleForm({
  scope,
  initialValues,
  onSubmit,
  disabled = false,
  staffOnly = false,
}) {
  const { t } = useTranslation()
  const submitting = useRef(false)

  const isTenant = scope === "tenant"
  const roles = isTenant ? tenantRoles : staffOnly ? ["STAFF"] : branchRoles
  const roleKey = isTenant ? "tenantRole" : "branchRole"

  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({
    resolver: zodResolver(isTenant ? tenantSchema : branchSchema),
    defaultValues: initialValues,
  })

  async function submit(event) {
    event.preventDefault()

    if (disabled || submitting.current) return

    submitting.current = true

    try {
      await handleSubmit(async values => {
        try {
          const result = await onSubmit(values)

          if (!result.ok) {
            setError("root.server", {
              type: "server",
              message: result.errorKey ?? errorKeys[result.reason] ?? "common.error.description",
            })
          }
        } catch {
          setError("root.server", {
            type: "server",
            message: "common.error.description",
          })
        }
      })()
    } finally {
      submitting.current = false
    }
  }

  const fieldError = name => errors[name] && t(errors[name].message)

  return (
    <form noValidate onSubmit={submit} className="grid gap-4">
      <FormField
        required
        label={t("organization.members.edit.role")}
        error={fieldError("role")}
      >
        {props => (
          <select
            {...props}
            {...register("role")}
            disabled={disabled || isSubmitting}
            className={selectClassName}
          >
            {roles.map(role => (
              <option key={role} value={role}>
                {t(`organization.members.${roleKey}.${role}`)}
              </option>
            ))}
          </select>
        )}
      </FormField>

      <FormField
        required
        label={t("organization.members.edit.status")}
        error={fieldError("status")}
      >
        {props => (
          <select
            {...props}
            {...register("status")}
            disabled={disabled || isSubmitting}
            className={selectClassName}
          >
            {statuses.map(status => (
              <option key={status} value={status}>
                {t(`organization.members.status.${status}`)}
              </option>
            ))}
          </select>
        )}
      </FormField>

      {errors.root?.server && (
        <FieldError message={t(errors.root.server.message)} />
      )}

      <div className="flex justify-end">
        <Button
          type="submit"
          disabled={disabled || isSubmitting}
          className="h-11"
        >
          <span role="status">
            {isSubmitting
              ? t("organization.members.edit.saving")
              : t("organization.members.edit.save")}
          </span>
        </Button>
      </div>
    </form>
  )
}
